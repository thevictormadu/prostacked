package dev.prostacked.core

import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/** A finding from an earlier AI review. [id] is its draft, whose fate shows whether it was published, kept or deleted. */
internal data class AiReviewFinding(val id: String, val anchor: LineAnchor, val body: String)

/** What the last AI review of a PR covered. Findings accumulate across reviews. */
internal data class AiReviewRecord(val head: String, val base: String, val uninspected: List<String>, val findings: List<AiReviewFinding>)

/** Private, per-account memory of AI reviews. It only guides later reviews, so an unreadable file counts as no history. */
internal class AiReviewHistory(private val directory: Path) {
    private fun path(account: String, repo: String, pr: Int) = directory.resolve(MessageDigest.getInstance("SHA-256")
        .digest("$account:$repo:$pr".toByteArray()).joinToString("") { "%02x".format(it) } + ".json")
    fun get(account: String, repo: String, pr: Int): AiReviewRecord? = runCatching {
        path(account, repo, pr).takeIf(Files::isRegularFile)?.let { json.fromJson(Files.readString(it), AiReviewRecord::class.java) }
            ?.takeIf { record -> record.head.isNotBlank() && record.findings.all { it.anchor.path.isNotBlank() } }
    }.getOrNull()
    fun record(account: String, pr: PullRequest, repo: String, uninspected: List<String>, drafts: List<ReviewDraft>) {
        val findings = get(account, repo, pr.number)?.findings.orEmpty() + drafts.mapNotNull { d -> d.anchor?.let { AiReviewFinding(d.id, it, d.body) } }
        writeJsonAtomically(path(account, repo, pr.number), AiReviewRecord(pr.headSha, pr.baseSha, uninspected, findings.takeLast(200)))
    }
}

internal enum class EarlierState { PUBLISHED, PRIVATE, RESOLVED, DISMISSED }

internal data class EarlierFinding(val id: String, val anchor: LineAnchor, val body: String, val state: EarlierState, val thread: ReviewThread? = null)

/** Deleting a draft or its published comment rejects the finding; a draft the author never saw stays private. */
internal fun earlierFindings(record: AiReviewRecord, drafts: List<ReviewDraft>, threads: List<ReviewThread>): List<EarlierFinding> {
    val saved = drafts.associateBy { it.id }
    return record.findings.map { finding ->
        val draft = saved[finding.id]
        val thread = threads.firstOrNull { thread -> thread.comments.any { "<!-- prostacked:${finding.id} -->" in it.body } }
        val state = when {
            thread != null -> if (thread.resolved) EarlierState.RESOLVED else EarlierState.PUBLISHED
            draft == null || draft.state == DraftState.PUBLISHED -> EarlierState.DISMISSED
            else -> EarlierState.PRIVATE
        }
        EarlierFinding(finding.id, draft?.anchor ?: finding.anchor, draft?.body ?: finding.body, state, thread)
    }
}

/** [changed] is null when the earlier revision is gone, so every file has to be reviewed again. */
internal data class ReviewFollowUp(val record: AiReviewRecord, val earlier: List<EarlierFinding>, val changed: Set<String>?) {
    val toCheck get() = earlier.filter { it.state == EarlierState.PUBLISHED || it.state == EarlierState.PRIVATE }
    fun files(snapshot: ReviewSnapshot) = if (changed == null) snapshot.files
        else snapshot.files.filter { it.path in changed || it.path in record.uninspected }
}

private val hunkHeader = Regex("(?m)^@@ -[0-9,]+ \\+[0-9,]+ @@.*$")

/**
 * Files whose own PR changes differ from the reviewed ones. Comparing the PR's diff at both revisions, rather than the
 * revisions themselves, keeps work that a rebase or merge brought in from the base branch out of the follow-up.
 */
internal fun changedSinceReview(git: GitWorkspace, remote: String, record: AiReviewRecord, snapshot: ReviewSnapshot, token: Cancellation): Set<String>? {
    fun run(vararg args: String) = git.runner.run(git.root, listOf("git") + args, cancellation = token)
    fun present(sha: String) = sha.isNotBlank() && run("cat-file", "-e", "$sha^{commit}").code == 0
    // A force-push can leave the reviewed commit on GitHub only.
    if (!present(record.head)) run("fetch", "--quiet", "--no-tags", "--no-write-fetch-head", "--refmap=", remote, record.head)
    if (!present(record.head) || !present(record.base)) return null
    fun changes(base: String, head: String): Map<String, String>? {
        val diff = run("-c", "core.quotepath=off", "diff", "--no-color", "--no-ext-diff", "--no-textconv", "--src-prefix=a/", "--dst-prefix=b/",
            "--submodule=short", "--find-renames", "--unified=3", "--diff-algorithm=myers", base, head)
        if (diff.code != 0) return null
        return diff.stdout.split(Regex("(?m)^(?=diff --git )")).filter(String::isNotEmpty).associate { section ->
            // Line numbers and blob ids move with a rebase. Binary changes are only visible in the blob ids.
            val content = if ("\nBinary files " in section) section
                else section.replace(hunkHeader, "@@").replace(Regex("(?m)^index [0-9a-f]+\\.\\.[0-9a-f]+"), "index")
            section.substringBefore('\n') to content
        }
    }
    val before = changes(record.base, record.head) ?: return null
    val now = changes(snapshot.pr.baseSha, snapshot.pr.headSha) ?: return null
    return snapshot.files.filter { file ->
        val key = "diff --git a/${file.previousPath ?: file.path} b/${file.path}"
        now[key] == null || now[key] != before[key]
    }.map { it.path }.toSet()
}

private fun text(value: String, limit: Int = 1500) = editablePublishedBody(value).let { if (it.length > limit) it.take(limit) + "…" else it }

internal fun followUpReviewPrompt(followUp: ReviewFollowUp, snapshot: ReviewSnapshot, batch: List<ChangedFile>): String {
    val paths = batch.flatMap { listOfNotNull(it.path, it.previousPath) }.toSet()
    val ours = followUp.earlier.mapNotNull { it.thread?.id }.toSet()
    val raised = followUp.earlier.filter { it.anchor.path in paths }.map {
        objectOf("path" to it.anchor.path, "line" to it.anchor.endLine, "commit" to it.anchor.commit,
            "status" to if (it.state == EarlierState.DISMISSED) "dismissed" else "raised", "comment" to text(it.body))
    } + snapshot.threads.filter { it.id !in ours && it.path in paths && it.comments.isNotEmpty() }.map {
        objectOf("path" to it.path, "line" to it.line, "status" to "raised", "comment" to text(it.comments.first().body))
    }
    return "\nFOLLOW-UP REVIEW: an earlier AI review covered published commit ${followUp.record.head}. " +
        (if (followUp.changed == null) "What changed since then could not be determined, so review the assigned files in full. "
        else "The assigned files changed since then or were not inspected. Compare them with that commit to focus on what is new. " +
            "After a rebase that comparison can include work from the base branch, which is not part of this PR. ") +
        "ALREADY_RAISED lists points made earlier by the AI or other reviewers. Do not report them again in any wording, even if they are still open; they are tracked separately. " +
        "The user rejected dismissed points: report one again only if the code it is about changed since its commit and the problem is real now. " +
        "Do not assume earlier points or replies are correct; check the code.\nALREADY_RAISED:\n${json.toJson(raised.takeLast(100))}\n"
}

internal enum class FindingStatus(val label: String) {
    ADDRESSED("Addressed"), PARTLY("Partly addressed"), NOT_ADDRESSED("Not addressed"), UNSURE("Can't tell")
}

/** [anchor] is where a private finding applies in the current diff, when the AI located it there. */
internal data class FindingCheck(val finding: EarlierFinding, val status: FindingStatus, val explanation: String,
                                 val evidence: String? = null, val anchor: LineAnchor? = null, val reply: String = "")

internal fun findingCheckPrompt(snapshot: ReviewSnapshot, findings: List<EarlierFinding>): String =
    "\nCheck whether each earlier review finding is resolved in the published code at head ${snapshot.pr.headSha} against base ${snapshot.pr.baseSha}. " +
        "This is a check of those findings only; do not look for new problems. " +
        "Findings are claims that may have been wrong, and a reply saying something is fixed is not proof: read the current code with git show or the file tools. " +
        "The fix may be in another file of the PR. Never use Git output-to-file options, external diff programs, run tests, modify files or publish anything. " +
        "A finding with visibility private was never shown to the PR author, so never describe it as ignored. " +
        "Return exactly one check per finding with its id. Use Addressed only when the current code proves it, with path and line pointing at that code, " +
        "or the path of a file this PR removed with line 0. For Partly addressed and Not addressed, set path, line and endLine to where the problem is now and explain what is missing. " +
        "Use Can't tell when evidence is missing, or when the finding was mistaken or no longer applies, and explain why. " +
        "For published findings that are partly or not addressed, reply is a short, polite answer in that conversation saying what is still missing; otherwise leave it empty. " +
        "Return {\"checks\":[{\"id\":\"1\",\"status\":\"Addressed|Partly addressed|Not addressed|Can't tell\",\"explanation\":\"...\",\"path\":\"...\",\"line\":1,\"endLine\":1,\"reply\":\"\"}]}. " +
        "Return only valid JSON.\nEARLIER_FINDINGS:\n" + json.toJson(findings.mapIndexed { index, it ->
            objectOf("id" to "${index + 1}", "visibility" to if (it.state == EarlierState.PRIVATE) "private" else "published",
                "path" to it.anchor.path, "side" to it.anchor.side, "startLine" to it.anchor.startLine, "endLine" to it.anchor.endLine,
                "reviewedCommit" to it.anchor.commit, "finding" to text(it.body, 4000),
                "replies" to it.thread?.comments.orEmpty().drop(1).takeLast(20).map { reply -> objectOf("author" to reply.author, "body" to text(reply.body)) })
        })

/** "Addressed" is only kept when the code the AI cites exists; anything missing or unproven becomes "Can't tell". */
internal fun findingChecks(git: GitWorkspace, snapshot: ReviewSnapshot, findings: List<EarlierFinding>, result: JsonObject, token: Cancellation): List<FindingCheck> {
    require(result.get("checks")?.isJsonArray == true) { "AI returned an incomplete check of the earlier findings. Retry the review." }
    fun field(item: JsonObject, name: String) = runCatching { item.str(name).trim() }.getOrDefault("")
    fun number(item: JsonObject, name: String) = runCatching { item.int(name) }.getOrDefault(-1)
    val answers = result.items("checks").groupBy { field(it, "id") }
    return findings.mapIndexed { index, finding ->
        val answer = answers["${index + 1}"]?.singleOrNull()
        val status = FindingStatus.entries.firstOrNull { it.label.equals(answer?.let { a -> field(a, "status") }?.replace('’', '\''), true) }
        val explanation = answer?.let { field(it, "explanation") }.orEmpty()
        if (answer == null || status == null || explanation.isEmpty())
            return@mapIndexed FindingCheck(finding, FindingStatus.UNSURE, "The AI didn't report on this finding.")
        val path = field(answer, "path"); val line = number(answer, "line")
        when (status) {
            FindingStatus.ADDRESSED -> {
                val lines = if (path.isBlank()) null else git.runner.run(git.root, listOf("git", "show", "${snapshot.pr.headSha}:$path"), cancellation = token)
                    .takeIf { it.code == 0 }?.stdout?.removeSuffix("\n")?.lineSequence()?.count()
                val evidence = when {
                    lines != null && line in 1..lines -> "$path:$line"
                    lines == null && line == 0 && snapshot.files.any { (it.status == "removed" && it.path == path) || it.previousPath == path } -> "$path (removed)"
                    else -> null
                }
                if (evidence != null) FindingCheck(finding, status, explanation, evidence)
                else FindingCheck(finding, FindingStatus.UNSURE, "The AI said this is addressed, but ProStacked couldn't find the code it cited.\n\n$explanation")
            }
            FindingStatus.UNSURE -> FindingCheck(finding, status, explanation)
            else -> {
                val anchor = runCatching {
                    LineAnchor(snapshot.pr.headSha, path, finding.anchor.side, line, number(answer, "endLine").coerceAtLeast(line))
                        .also { DiffAnchors.validate(it, snapshot.files.first { file -> file.path == path }) }
                }.getOrNull()
                FindingCheck(finding, status, explanation, if (path.isNotBlank() && line > 0) "$path:$line" else null, anchor,
                    if (finding.state == EarlierState.PUBLISHED) field(answer, "reply") else "")
            }
        }
    }
}

/** Shown on the published conversation, next to its Resolve action. */
internal fun followUpAssessment(check: FindingCheck): Assessment? = check.finding.thread?.let { thread ->
    Assessment(thread.id, when (check.status) {
        FindingStatus.ADDRESSED -> "Already addressed"
        FindingStatus.UNSURE -> "Needs context"
        else -> check.status.label
    }, check.explanation, listOfNotNull(check.evidence), check.reply)
}

/** Moves an unpublished finding to the current lines, or marks it as addressed. The user's text is never changed. */
internal fun followUpDraft(draft: ReviewDraft, check: FindingCheck): ReviewDraft = when {
    draft.id != check.finding.id || draft.body != check.finding.body || draft.anchor != check.finding.anchor ||
        draft.state !in setOf(DraftState.DRAFT, DraftState.READY, DraftState.NEEDS_RECHECK) -> draft
    check.status == FindingStatus.ADDRESSED -> draft.copy(addressed = true)
    check.status == FindingStatus.UNSURE || check.anchor == null -> draft.copy(addressed = false)
    else -> draft.copy(anchor = check.anchor, state = DraftState.DRAFT, error = null, addressed = false)
}
