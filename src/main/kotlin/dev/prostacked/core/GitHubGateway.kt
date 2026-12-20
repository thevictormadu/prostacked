package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.google.gson.JsonObject
import java.net.URLEncoder
import java.nio.file.Path
import java.util.Base64

// A conflict can be reported even when the overall merge status is BLOCKED.
internal fun JsonObject.githubMergeState(): String =
    if (str("mergeable") == "CONFLICTING") "DIRTY" else str("mergeStateStatus")

open class GitHubGateway(val root: Path, val runner: ProcessRunner) {
    open fun api(endpoint: String, method: String = "GET", body: JsonObject? = null): JsonElement {
        val args = mutableListOf("gh", "api", "--hostname", "github.com", "-X", method, endpoint,
            "-H", "Accept: application/vnd.github+json", "-H", "X-GitHub-Api-Version: 2026-03-10")
        if (body != null) args.addAll(listOf("--input", "-"))
        // Headers give rate-limit state; GET responses are revalidated with their ETag, and a 304 costs no quota.
        args.add("-i")
        val cacheKey = endpoint.takeIf { method == "GET" }
        val cached = cacheKey?.let(GitHubRateLimits.responses::get)
        if (cached != null) args.addAll(listOf("-H", "If-None-Match: ${cached.etag}"))
        val raw = runner.run(root, args, body?.let(json::toJson))
        val response = parseGhResponse(raw.stdout)
        GitHubRateLimits.record(response.headers)
        val result = if (response.status == 304 && cached != null) cached.body
        else raw.copy(stdout = response.body).checked("GitHub $method ${endpoint.substringBefore('?')}").also { text ->
            val etag = response.headers["etag"]
            if (cacheKey != null && etag != null) GitHubRateLimits.responses.put(cacheKey, etag, text)
        }
        return if (result.isBlank()) JsonObject() else JsonParser.parseString(result)
    }
    fun pages(endpoint: String, collection: String? = null): List<JsonObject> {
        val all = mutableListOf<JsonObject>()
        var page = 1
        while (true) {
            val response = api(endpoint + (if ('?' in endpoint) "&" else "?") + "per_page=100&page=$page")
            val items = if (collection == null) response.asJsonArray.map { it.obj() } else response.obj().items(collection)
            all.addAll(items)
            if (items.size < 100) break
            page++
        }
        return all
    }
    fun graphql(query: String, variables: JsonObject): JsonObject {
        val response = api("graphql", "POST", objectOf("query" to query, "variables" to variables)).obj()
        check(!response.has("errors")) { "GitHub GraphQL: ${response.get("errors")}" }
        return response.child("data")
    }
    fun account(): String = api("user").obj().str("login")
    fun repository(): Repository {
        val value = JsonParser.parseString(runner.run(root, listOf("gh", "repo", "view", "--json", "nameWithOwner,url")).checked("Find repository")).obj()
        require(value.str("url").startsWith("https://github.com/")) { "This release supports GitHub.com repositories." }
        val parts = value.str("nameWithOwner").split('/')
        require(parts.size == 2)
        val git = GitWorkspace(root, runner)
        val remote = git.remotes().firstOrNull { name -> git.git("remote", "get-url", name).removeSuffix(".git").endsWith(parts.joinToString("/")) } ?: "origin"
        return Repository(root, parts[0], parts[1], remote)
    }
    private fun pr(o: JsonObject): PullRequest = PullRequest(o.int("number"), o.str("title"), o.str("body"),
        o.child("user").str("login"), o.child("head").str("ref"), o.child("base").str("ref"),
        o.child("head").str("sha"), o.child("base").str("sha"),
        if (o.bool("merged") || o.str("merged_at").isNotBlank()) "merged" else o.str("state"), o.bool("draft"),
        o.str("html_url"), o.str("node_id"), o.child("head").child("repo").str("full_name"), o.str("mergeable_state"),
        createdAt = o.str("created_at"), updatedAt = o.str("updated_at"),
        avatarUrl = o.child("user").str("avatar_url").takeIf(String::isNotBlank),
        labels = o.items("labels").map { it.str("name") }, assignees = o.items("assignees").map { it.str("login") })
    open fun pull(repo: Repository, number: Int): PullRequest {
        val pull = pr(api("repos/${repo.slug}/pulls/$number").obj())
        val summary = runCatching {
            graphql("query(\$owner:String!,\$name:String!,\$number:Int!){repository(owner:\$owner,name:\$name){pullRequest(number:\$number){headRefOid mergeable mergeStateStatus reviewDecision commits(last:1){nodes{commit{statusCheckRollup{state}}}}}}}",
                objectOf("owner" to repo.owner, "name" to repo.name, "number" to number)).child("repository").child("pullRequest")
        }.getOrNull()
        // A query failure or intervening push must not leave a previously enabled Merge button.
        if (summary == null || summary.str("headRefOid") != pull.headSha) return pull.copy(mergeable = "unknown")
        return pull.copy(mergeable = summary.githubMergeState().lowercase(), reviewDecision = summary.str("reviewDecision"),
            checksStatus = summary.rollup().str("state"),
            onlyOptionalCheckIssues = number in optionalCheckIssues(repo, mapOf(number to summary)))
    }
    fun pulls(repo: Repository, state: String = "open"): List<PullRequest> {
        val rows = pages("repos/${repo.slug}/pulls?state=$state&sort=updated&direction=desc")
        val summaries = runCatching { summaries(repo, state) }.getOrDefault(emptyMap())
        val optional = optionalCheckIssues(repo, summaries)
        return rows.map { row ->
            val pull = pr(row)
            val data = summaries[pull.number]
            val summary = data?.takeIf { pull.headSha.isNotBlank() && it.str("headRefOid") == pull.headSha }
            val merge = summary?.githubMergeState()?.lowercase() ?: "unknown"
            pull.copy(mergeable = merge, reviewDecision = summary?.str("reviewDecision").orEmpty(),
                checksStatus = summary?.rollup()?.str("state").orEmpty(),
                onlyOptionalCheckIssues = summary != null && pull.number in optional,
                requestedReviewers = row.items("requested_reviewers").map { it.str("login") },
                commentCount = data?.get("totalCommentsCount")?.takeUnless { it.isJsonNull }?.asInt)
        }
    }
    fun pullForBranch(repo: Repository, branch: String, currentPr: Int): PullRequest? {
        val head = URLEncoder.encode("${repo.owner}:$branch", Charsets.UTF_8)
        val candidates = pages("repos/${repo.slug}/pulls?state=all&head=$head&sort=updated&direction=desc").map(::pr)
        return baseBranchPullRequest(repo.slug, branch, currentPr, candidates)
    }
    private fun summaries(repo: Repository, state: String): Map<Int, JsonObject> {
        val values = mutableMapOf<Int, JsonObject>(); var cursor: String? = null
        val states = if (state == "open") "[OPEN]" else "[OPEN,CLOSED,MERGED]"
        do {
            val query = "query(\$owner:String!,\$name:String!,\$cursor:String){repository(owner:\$owner,name:\$name){pullRequests(first:100,after:\$cursor,states:$states,orderBy:{field:UPDATED_AT,direction:DESC}){nodes{number totalCommentsCount headRefOid mergeable mergeStateStatus reviewDecision commits(last:1){nodes{commit{statusCheckRollup{state}}}}}pageInfo{hasNextPage endCursor}}}}"
            val c = graphql(query, objectOf("owner" to repo.owner, "name" to repo.name, "cursor" to cursor)).child("repository").child("pullRequests")
            c.items("nodes").forEach { values[it.int("number")] = it }
            cursor = c.child("pageInfo").str("endCursor").takeIf { c.child("pageInfo").bool("hasNextPage") }
        } while (cursor != null)
        return values
    }
    fun jobLog(url: String): String {
        val match = Regex("https://github\\.com/([^/]+/[^/]+)/actions/runs/\\d+/job/(\\d+).*").matchEntire(url)
            ?: error("This check uses an external provider. Open Details for its full output.")
        val args = listOf("gh", "api", "--hostname", "github.com", "repos/${match.groupValues[1]}/actions/jobs/${match.groupValues[2]}/logs")
        var result = runner.run(root, args)
        // Newer gh versions reject terminal sequences; older versions lack this flag.
        if (result.code != 0 && result.stderr.contains("terminal escape sequences") &&
            result.stderr.contains("--allow-escape-sequences")) {
            result = runner.run(root, args + "--allow-escape-sequences")
        }
        return plainJobLog(result.checked("Fetch job log"))
    }

    fun files(repo: Repository, number: Int, expectedHead: String? = null): List<ChangedFile> {
        val rows = pages("repos/${repo.slug}/pulls/$number/files")
        // Unknown is distinct from unviewed: a failed query must not silently clear checkmarks.
        val viewed = runCatching { viewedFiles(repo, number, expectedHead) }.getOrDefault(emptyMap())
        return rows.map {
            ChangedFile(it.str("filename"), it.str("previous_filename").ifBlank { null }, it.str("status"), it.int("additions"), it.int("deletions"), it.str("patch").ifBlank { null }, viewed[it.str("filename")])
        }
    }
    private fun viewedFiles(repo: Repository, number: Int, expectedHead: String?): Map<String, Boolean> {
        val values = mutableMapOf<String, Boolean>(); var cursor: String? = null
        do {
            val query = "query(\$owner:String!,\$name:String!,\$number:Int!,\$cursor:String){repository(owner:\$owner,name:\$name){pullRequest(number:\$number){headRefOid files(first:100,after:\$cursor){nodes{path viewerViewedState}pageInfo{hasNextPage endCursor}}}}}"
            val pr = graphql(query, objectOf("owner" to repo.owner, "name" to repo.name, "number" to number, "cursor" to cursor))
                .child("repository").child("pullRequest")
            check(expectedHead == null || pr.str("headRefOid") == expectedHead) { "PR changed while loading viewed status. Refresh to reload." }
            val connection = pr.child("files")
            connection.items("nodes").forEach {
                when (it.str("viewerViewedState")) {
                    "VIEWED" -> values[it.str("path")] = true
                    "UNVIEWED", "DISMISSED" -> values[it.str("path")] = false
                }
            }
            cursor = connection.child("pageInfo").str("endCursor").takeIf { connection.child("pageInfo").bool("hasNextPage") }
        } while (cursor != null)
        return values
    }
    private fun comment(o: JsonObject): ReviewComment {
        val copilot = o.bool("is_copilot_code_review")
        return ReviewComment(o.long("id"), o.str("node_id"), o.child("user").str("login"), o.str("body"), o.str("html_url"), o.str("created_at"),
            avatarUrl = o.child("user").str("avatar_url").takeIf(String::isNotBlank), isCopilotReview = copilot,
            copilotSeverity = if (copilot) CopilotSeverity.fromGitHub(o.str("copilot_code_review_severity")) else null)
    }
    fun reviewComment(repo: Repository, id: Long): ReviewComment {
        require(id > 0)
        return comment(api("repos/${repo.slug}/pulls/comments/$id").obj())
    }
    fun updateReviewComment(repo: Repository, id: Long, body: String): ReviewComment {
        require(id > 0 && body.isNotBlank())
        return comment(api("repos/${repo.slug}/pulls/comments/$id", "PATCH", objectOf("body" to body)).obj())
    }
    fun deleteReviewComment(repo: Repository, id: Long) {
        require(id > 0)
        api("repos/${repo.slug}/pulls/comments/$id", "DELETE")
    }
    open fun reviewComments(repo: Repository, number: Int) = pages("repos/${repo.slug}/pulls/$number/comments").map(::comment)
    open fun conversation(repo: Repository, number: Int) = pages("repos/${repo.slug}/issues/$number/comments").map(::comment)
    fun activity(repo: Repository, number: Int): List<PullRequestActivity> {
        val events = pages("repos/${repo.slug}/issues/$number/timeline")
        // Timeline commits carry only the git author; the PR commits endpoint has the linked GitHub user.
        val commitUsers = if (events.none { it.str("event") == "committed" }) emptyMap() else
            runCatching { pages("repos/${repo.slug}/pulls/$number/commits").associate { it.str("sha") to it.child("author") } }.getOrDefault(emptyMap())
        return PullRequestTimeline.parse(events, commitUsers)
    }
    open fun reviews(repo: Repository, number: Int) = pages("repos/${repo.slug}/pulls/$number/reviews")
    private val commentFields = "nodes { databaseId id author { login avatarUrl(size: 48) } body url createdAt viewerCanUpdate viewerCanDelete pullRequestReview { state } } pageInfo { hasNextPage endCursor }"
    fun threads(repo: Repository, number: Int): List<ReviewThread> {
        val result = mutableListOf<ReviewThread>(); var cursor: String? = null
        do {
            val query = "query(\$owner:String!,\$name:String!,\$number:Int!,\$cursor:String){repository(owner:\$owner,name:\$name){pullRequest(number:\$number){reviewThreads(first:100,after:\$cursor){nodes{id path line startLine diffSide isResolved isOutdated viewerCanResolve viewerCanUnresolve comments(first:100){$commentFields}} pageInfo{hasNextPage endCursor}}}}}"
            val connection = graphql(query, objectOf("owner" to repo.owner, "name" to repo.name, "number" to number, "cursor" to cursor))
                .child("repository").child("pullRequest").child("reviewThreads")
            connection.items("nodes").forEach { t ->
                var comments = t.child("comments")
                val values = mutableListOf<ReviewComment>()
                while (true) {
                    values.addAll(comments.items("nodes").filter { it.child("pullRequestReview").str("state") != "PENDING" }.map { c -> ReviewComment(c.long("databaseId"), c.str("id"), c.child("author").str("login"), c.str("body"), c.str("url"), c.str("createdAt"),
                        avatarUrl = c.child("author").str("avatarUrl").takeIf(String::isNotBlank),
                        viewerCanUpdate = c.get("viewerCanUpdate")?.takeUnless { it.isJsonNull }?.asBoolean,
                        viewerCanDelete = c.get("viewerCanDelete")?.takeUnless { it.isJsonNull }?.asBoolean) })
                    if (!comments.child("pageInfo").bool("hasNextPage")) break
                    comments = graphql("query(\$id:ID!,\$cursor:String){node(id:\$id){... on PullRequestReviewThread{comments(first:100,after:\$cursor){$commentFields}}}}",
                        objectOf("id" to t.str("id"), "cursor" to comments.child("pageInfo").str("endCursor"))).child("node").child("comments")
                }
                result.add(ReviewThread(t.str("id"), t.str("path"), t.int("line").takeIf { it > 0 }, t.int("startLine").takeIf { it > 0 },
                    if (t.str("diffSide") == "LEFT") DiffSide.LEFT else DiffSide.RIGHT, t.bool("isResolved"), t.bool("isOutdated"), values, t.bool("viewerCanResolve"), t.bool("viewerCanUnresolve")))
            }
            cursor = connection.child("pageInfo").str("endCursor").takeIf { connection.child("pageInfo").bool("hasNextPage") }
        } while (cursor != null)
        if (result.isEmpty()) return result
        // REST exposes Copilot provenance/severity; GraphQL supplies thread grouping and anchors.
        // Optional metadata must never prevent the underlying review conversations from loading.
        val metadata = runCatching { reviewComments(repo, number).associateBy { it.id } }.getOrDefault(emptyMap())
        return result.filter { it.comments.isNotEmpty() }.map { thread -> thread.copy(comments = thread.comments.map { comment ->
            val details = metadata[comment.id]
            comment.copy(isCopilotReview = details?.isCopilotReview == true, copilotSeverity = details?.copilotSeverity)
        }) }
    }
    fun checks(repo: Repository, pr: PullRequest): List<CheckResult> {
        val runs = pages("repos/${repo.slug}/commits/${pr.headSha}/check-runs", "check_runs").map {
            CheckResult(it.str("name"), it.str("status"), it.str("conclusion"), it.str("details_url"), it.child("output").str("summary") + "\n" + it.child("output").str("text"))
        }
        val statuses = pages("repos/${repo.slug}/commits/${pr.headSha}/statuses").distinctBy { it.str("context") }.map {
            CheckResult(it.str("context"), it.str("state"), it.str("state"), it.str("target_url"), it.str("description"))
        }
        return runs + statuses
    }
    fun content(repo: Repository, path: String, sha: String): String {
        publishedLocalContent(root, runner, path, sha)?.let { return it }
        val encoded = path.split('/').joinToString("/") { URLEncoder.encode(it, Charsets.UTF_8).replace("+", "%20") }
        val o = api("repos/${repo.slug}/contents/$encoded?ref=$sha").obj()
        check(o.str("encoding") == "base64") { "This file is too large or unavailable as text. Open it on GitHub." }
        val bytes = Base64.getMimeDecoder().decode(o.str("content"))
        check(bytes.none { it == 0.toByte() }) { "Binary files cannot be reviewed as text." }
        return String(bytes, Charsets.UTF_8)
    }
    fun requestReview(repo: Repository, number: Int, users: List<String>, teams: List<String>) =
        api("repos/${repo.slug}/pulls/$number/requested_reviewers", "POST", objectOf("reviewers" to users, "team_reviewers" to teams))
    fun state(repo: Repository, number: Int, open: Boolean) = api("repos/${repo.slug}/pulls/$number", "PATCH", objectOf("state" to if (open) "open" else "closed"))
    fun markReady(pr: PullRequest) = graphql("mutation(\$id:ID!){markPullRequestReadyForReview(input:{pullRequestId:\$id}){pullRequest{id}}}", objectOf("id" to pr.nodeId))
    fun resolve(thread: ReviewThread) = graphql("mutation(\$id:ID!){${if (thread.resolved) "unresolveReviewThread" else "resolveReviewThread"}(input:{threadId:\$id}){thread{id}}}", objectOf("id" to thread.id))
    fun merge(repo: Repository, pr: PullRequest, method: String): String {
        require(method in setOf("merge", "squash", "rebase"))
        val current = pull(repo, pr.number)
        check(current.headSha == pr.headSha) { "The PR changed. Refresh and review it before merging." }
        current.mergeBlockedReason()?.let { error("Cannot merge: $it") }
        return runner.run(root, listOf("gh", "pr", "merge", pr.number.toString(), "--repo", repo.slug, "--$method", "--match-head-commit", pr.headSha))
            .checked("Merge PR #${pr.number}")
    }
    fun openPullForBranches(repo: Repository, head: String, base: String): PullRequest? {
        val encodedHead = URLEncoder.encode("${repo.owner}:$head", Charsets.UTF_8)
        val encodedBase = URLEncoder.encode(base, Charsets.UTF_8)
        val candidates = pages("repos/${repo.slug}/pulls?state=open&head=$encodedHead&base=$encodedBase").map(::pr)
        return existingOpenPullRequest(candidates, repo.slug, head, base)
    }
    fun createPull(repo: Repository, head: String, base: String, title: String, body: String, draft: Boolean) =
        pr(api("repos/${repo.slug}/pulls", "POST", objectOf("head" to head, "base" to base, "title" to title, "body" to body, "draft" to draft)).obj())
    /** Remote branches, most recently committed first with the default branch pinned; name order if GraphQL is unavailable. */
    fun branches(repo: Repository): RemoteBranches = runCatching {
        val refs = mutableListOf<BranchRef>(); var cursor: String? = null; var default = ""; var page = 0
        do {
            val query = "query(\$owner:String!,\$name:String!,\$cursor:String){repository(owner:\$owner,name:\$name){defaultBranchRef{name} refs(refPrefix:\"refs/heads/\",first:100,after:\$cursor,orderBy:{field:TAG_COMMIT_DATE,direction:DESC}){nodes{name target{...on Commit{committedDate}}}pageInfo{hasNextPage endCursor}}}}"
            val repository = graphql(query, objectOf("owner" to repo.owner, "name" to repo.name, "cursor" to cursor)).child("repository")
            default = repository.child("defaultBranchRef").str("name")
            val c = repository.child("refs")
            c.items("nodes").forEach { node ->
                val time = runCatching { java.time.Instant.parse(node.child("target").str("committedDate")).epochSecond }.getOrDefault(0)
                refs.add(BranchRef(node.str("name"), "refs/heads/${node.str("name")}", false, time))
            }
            cursor = c.child("pageInfo").str("endCursor").takeIf { c.child("pageInfo").bool("hasNextPage") }
        } while (cursor != null && ++page < 20)
        RemoteBranches(refs.byRecency().pinned(default) { it.name }, default.ifEmpty { null })
    }.getOrElse { RemoteBranches(pages("repos/${repo.slug}/branches").map { BranchRef(it.str("name"), "refs/heads/${it.str("name")}", false) }.sortedBy { it.name }, null) }
    fun changePullBase(repo: Repository, number: Int, base: String) =
        api("repos/${repo.slug}/pulls/$number", "PATCH", objectOf("base" to base))
    fun updatePull(repo: Repository, number: Int, title: String, body: String, base: String) =
        api("repos/${repo.slug}/pulls/$number", "PATCH", objectOf("title" to title, "body" to body, "base" to base))
    fun viewed(pr: PullRequest, path: String, viewed: Boolean) = graphql("mutation(\$id:ID!,\$path:String!){${if (viewed) "markFileAsViewed" else "unmarkFileAsViewed"}(input:{pullRequestId:\$id,path:\$path}){pullRequest{id}}}", objectOf("id" to pr.nodeId, "path" to path))
    open fun postComment(repo: Repository, draft: ReviewDraft): String {
        val endpoint = when (draft.kind) {
            DraftKind.REPLY -> "repos/${repo.slug}/pulls/${draft.pr}/comments/${draft.replyTo}/replies"
            DraftKind.GENERAL -> "repos/${repo.slug}/issues/${draft.pr}/comments"
            else -> error("Inline comments are published as a review.")
        }
        return api(endpoint, "POST", objectOf("body" to draft.publishedBody)).obj().long("id").toString()
    }
    open fun postReview(repo: Repository, pr: PullRequest, drafts: List<ReviewDraft>): String {
        val summary = drafts.firstOrNull { it.kind == DraftKind.REVIEW }
        val comments = drafts.filter { it.kind == DraftKind.INLINE }.map { d ->
            val a = requireNotNull(d.anchor)
            objectOf("path" to a.path, "side" to a.side.name, "line" to a.endLine, "body" to d.publishedBody).apply {
                if (a.startLine != a.endLine) { addProperty("start_line", a.startLine); addProperty("start_side", a.side.name) }
            }
        }
        return api("repos/${repo.slug}/pulls/${pr.number}/reviews", "POST", objectOf("commit_id" to pr.headSha,
            "event" to (summary?.reviewEvent ?: "COMMENT"), "body" to (summary?.publishedBody ?: ""), "comments" to comments)).obj().long("id").toString()
    }
}
