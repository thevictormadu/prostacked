package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.*

class PullRequestCreationTest {
    @TempDir lateinit var temp: Path
    private val runner = ProcessRunner()
    private val base = CreationBranch("main", "refs/heads/main", true)
    private val head = CreationBranch("feature/new", "refs/heads/feature/new", true)
    private fun setup(): Pair<Repository, GitWorkspace> {
        val root = Files.createDirectory(temp.resolve("clone"))
        val git = GitWorkspace(root, runner)
        git.git("init", "-b", "main"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(root.resolve("a file.txt"), "before\n"); git.git("add", "."); commit(git, "Initial")
        val bare = temp.resolve("remote.git")
        git.git("init", "--bare", bare.toString()); git.git("remote", "add", "origin", bare.toString()); git.git("push", "origin", "main")
        git.git("switch", "-c", head.name)
        Files.writeString(root.resolve("a file.txt"), "after\n"); Files.writeString(root.resolve("new.txt"), "new\n")
        git.git("add", "."); commit(git, "Add the feature")
        git.git("switch", "main")
        return Repository(root, "acme", "app") to git
    }
    private fun commit(git: GitWorkspace, message: String) = git.git("-c", "commit.gpgsign=false", "commit", "-m", message)
    private class Api(repo: Repository, runner: ProcessRunner) : GitHubGateway(repo.root, runner) {
        val calls = mutableListOf<Triple<String, String, JsonObject?>>()
        var failMetadata = false
        var failLookup = false
        var concurrentCreation = false
        var existing = emptyList<JsonObject>()
        override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
            calls.add(Triple(endpoint, method, body))
            if (endpoint.contains("/pulls?state=open")) {
                if (failLookup) error("network unavailable")
                return json.toJsonTree(existing)
            }
            if (endpoint.endsWith("/pulls") && method == "POST" && concurrentCreation) {
                existing = listOf(openPull())
                error("A pull request already exists")
            }
            if (endpoint.endsWith("/pulls") && method == "POST") return objectOf("number" to 42, "title" to body!!.str("title"), "body" to body.str("body"),
                "state" to "open", "draft" to body.bool("draft"), "html_url" to "https://github.com/acme/app/pull/42",
                "head" to objectOf("ref" to body.str("head"), "repo" to objectOf("full_name" to "acme/app")), "base" to objectOf("ref" to body.str("base")))
            if (method == "PATCH") {
                if (failMetadata) error("permission denied")
                return objectOf("assignees" to listOf(objectOf("login" to "alex")), "labels" to listOf(objectOf("name" to "bug")))
            }
            if (method == "POST") return objectOf()
            if (endpoint == "repos/acme/app") return objectOf("default_branch" to "main", "owner" to objectOf("type" to "Organization"))
            if (endpoint.contains("/collaborators?")) return json.toJsonTree(listOf(objectOf("login" to "me"), objectOf("login" to "alex", "avatar_url" to "https://avatars.githubusercontent.com/u/7")))
            if (endpoint.contains("/teams?")) return json.toJsonTree(listOf(objectOf("slug" to "engineering", "name" to "Engineering")))
            if (endpoint.contains("/assignees?")) return json.toJsonTree(listOf(objectOf("login" to "alex")))
            if (endpoint.contains("/labels?")) return json.toJsonTree(listOf(objectOf("name" to "bug", "color" to "ff0000")))
            error("Unexpected request: $method $endpoint")
        }
    }
    companion object {
        private fun openPull(head: String = "feature/new", base: String = "main", repository: String = "acme/app", state: String = "open", draft: Boolean = false) =
            objectOf("number" to 17, "title" to "Existing", "state" to state, "draft" to draft, "html_url" to "https://github.com/acme/app/pull/17",
                "head" to objectOf("ref" to head, "repo" to objectOf("full_name" to repository)), "base" to objectOf("ref" to base))
    }
    @Test fun `open draft duplicate blocks creation before any push or API write`() {
        val (repo, git) = setup(); val api = Api(repo, runner).apply { existing = listOf(openPull(draft = true)) }
        val engine = PullRequestCreation(repo, runner, api)
        val request = PullCreationRequest(engine.preview(base, head, Cancellation()), "Title", "", false, emptyList(), emptyList(), emptyList())
        assertEquals(17, engine.existing(head.name, base.name, Cancellation())?.number)
        val error = assertFailsWith<ExistingPullRequestException> { engine.create(request, Cancellation()) }
        assertEquals(17, error.pullRequest.number)
        assertTrue(api.calls.all { it.second == "GET" })
        assertTrue(git.git("ls-remote", "origin", "refs/heads/feature/new").isEmpty())
        assertTrue(api.calls.first().first.contains("head=acme%3Afeature%2Fnew&base=main"))
    }
    @Test fun `closed PRs other target branches and same branch name in forks do not block creation`() {
        val (repo, _) = setup(); val api = Api(repo, runner).apply {
            existing = listOf(openPull(state = "closed"), openPull(base = "release"), openPull(repository = "someone/app"))
        }
        val engine = PullRequestCreation(repo, runner, api)
        assertNull(engine.existing(head.name, base.name, Cancellation()))
        val result = engine.create(PullCreationRequest(engine.preview(base, head, Cancellation()), "Title", "", false, emptyList(), emptyList(), emptyList()), Cancellation())
        assertTrue(result.created); assertEquals(42, result.pr.number)
    }
    @Test fun `failed duplicate lookup stops before pushing or creating`() {
        val (repo, git) = setup(); val api = Api(repo, runner).apply { failLookup = true }
        val engine = PullRequestCreation(repo, runner, api)
        assertFailsWith<IllegalStateException> {
            engine.create(PullCreationRequest(engine.preview(base, head, Cancellation()), "Title", "", false, emptyList(), emptyList(), emptyList()), Cancellation())
        }
        assertTrue(api.calls.all { it.second == "GET" })
        assertTrue(git.git("ls-remote", "origin", "refs/heads/feature/new").isEmpty())
    }
    @Test fun `PR created by another client during submission is returned as an existing PR`() {
        val (repo, _) = setup(); val api = Api(repo, runner).apply { concurrentCreation = true }
        val engine = PullRequestCreation(repo, runner, api)
        assertNull(engine.existing(head.name, base.name, Cancellation()))
        val duplicate = assertFailsWith<ExistingPullRequestException> {
            engine.create(PullCreationRequest(engine.preview(base, head, Cancellation()), "Title", "", false, emptyList(), emptyList(), emptyList()), Cancellation())
        }
        assertEquals(17, duplicate.pullRequest.number)
        assertEquals(1, api.calls.count { it.second == "POST" })
        assertTrue(api.calls.none { it.second == "PATCH" })
    }
    @Test fun `comparison shows committed merge-base changes without switching or touching local edits`() {
        val (repo, git) = setup(); val api = Api(repo, runner); val engine = PullRequestCreation(repo, runner, api)
        Files.writeString(repo.root.resolve("base-only.txt"), "base update\n"); git.git("add", "."); commit(git, "Base moved")
        Files.writeString(repo.root.resolve("a file.txt"), "unsaved local work\n")
        val before = git.raw("status", "--porcelain")
        val preview = engine.preview(base, head, Cancellation())
        assertEquals(listOf("a file.txt", "new.txt"), preview.files.map { it.path })
        assertEquals(1, preview.commits.size)
        assertEquals("before\n", engine.fileContent(preview, preview.files.first(), true, Cancellation()))
        assertEquals("after\n", engine.fileContent(preview, preview.files.first(), false, Cancellation()))
        assertEquals("main", git.branch()); assertEquals(before, git.raw("status", "--porcelain"))
        assertEquals("unsaved local work\n", Files.readString(repo.root.resolve("a file.txt")))
        assertTrue(api.calls.isEmpty())
    }
    @Test fun `creation pushes the reviewed commit then applies users teams assignees and labels`() {
        val (repo, git) = setup(); val api = Api(repo, runner); val engine = PullRequestCreation(repo, runner, api)
        val preview = engine.preview(base, head, Cancellation())
        val request = PullCreationRequest(preview, "New feature", "Reviewed description", false,
            listOf(CreationOption("alex", "@alex"), CreationOption("engineering", "Engineering", true)), listOf("alex"), listOf("bug"))
        val result = engine.create(request, Cancellation())
        assertEquals(42, result.pr.number); assertTrue(result.warnings.isEmpty()); assertEquals("main", git.branch())
        assertTrue(git.git("ls-remote", "origin", "refs/heads/feature/new").startsWith(preview.headSha))
        val create = api.calls.single { it.first.endsWith("/pulls") }.third!!
        assertEquals("feature/new", create.str("head")); assertEquals("main", create.str("base")); assertEquals(request.body, create.str("body"))
        val review = api.calls.single { it.first.endsWith("/requested_reviewers") }.third!!
        assertEquals("alex", review.getAsJsonArray("reviewers")[0].asString)
        assertEquals("engineering", review.getAsJsonArray("team_reviewers")[0].asString)
    }
    @Test fun `changed branches and invalid draft review requests are stopped before publishing`() {
        val (repo, git) = setup(); val api = Api(repo, runner); val engine = PullRequestCreation(repo, runner, api)
        val preview = engine.preview(base, head, Cancellation())
        val request = PullCreationRequest(preview, "Title", "", true, listOf(CreationOption("alex", "@alex")), emptyList(), emptyList())
        assertFailsWith<IllegalArgumentException> { engine.create(request, Cancellation()) }
        git.git("branch", "-f", head.name, "main")
        assertFailsWith<IllegalStateException> { engine.create(request.copy(draft = false), Cancellation()) }
        assertTrue(api.calls.isEmpty()); assertTrue(git.git("ls-remote", "origin", "refs/heads/feature/new").isEmpty())
    }
    @Test fun `metadata failure preserves the created PR instead of reporting creation failed`() {
        val (repo, _) = setup(); val api = Api(repo, runner).apply { failMetadata = true }; val engine = PullRequestCreation(repo, runner, api)
        val result = engine.create(PullCreationRequest(engine.preview(base, head, Cancellation()), "Title", "", false, emptyList(), listOf("alex"), listOf("bug")), Cancellation())
        assertEquals(42, result.pr.number); assertTrue(result.warnings.single().contains("permission denied"))
        assertEquals(1, api.calls.count { it.first.endsWith("/pulls") && it.second == "POST" })
    }
    @Test fun `options combine local and remote branches and exclude the author from reviewers`() {
        val (repo, _) = setup(); val options = PullRequestCreation(repo, runner, Api(repo, runner)).options("me", Cancellation())
        assertEquals("main", options.defaultBase)
        assertTrue(options.bases.all { it.ref.startsWith("refs/remotes/origin/") })
        assertTrue(options.heads.any { it.name == "feature/new" && it.local })
        assertEquals("main", options.heads.first().name, "the current branch is pinned first")
        assertEquals("main", options.bases.first().name, "the default branch is pinned first")
        assertTrue(options.heads.all { it.updated > 0 })
        assertEquals(setOf("alex", "engineering"), options.reviewers.map { it.id }.toSet())
        assertEquals("ff0000", options.labels.single().color)
        val alex = options.reviewers.single { it.id == "alex" }
        assertTrue(alex.person); assertEquals("https://avatars.githubusercontent.com/u/7", alex.avatarUrl)
        assertTrue(options.assignees.all { it.person }); assertFalse(options.labels.single().person)
    }
    @Test fun `description uses the selected AI provider and returns editable text without a GitHub write`() {
        val (repo, _) = setup(); val api = Api(repo, runner)
        val fake = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() == "codex") {
                    assertTrue(arguments.contains("read-only")); assertTrue(input!!.contains("Inspect the committed comparison")); assertFalse(input.contains("Add the feature")); assertTrue(input.contains("Testing"))
                    return CommandResult(0, "{\"description\":\"## Summary\\nAdd the feature.\\n## Testing\\nNot verified.\"}", "")
                }
                return super.run(root, arguments, input, cancellation, timeout, onLine)
            }
        }
        val engine = PullRequestCreation(repo, fake, api)
        val text = engine.description(engine.preview(base, head, Cancellation()), "Feature", AiProvider.CODEX, CopilotOptions(), ReviewPreferences(), Cancellation())
        assertTrue(text.contains("## Summary")); assertTrue(api.calls.isEmpty())
    }
    @Test fun `a stack layer must sit on a published base and must not need a force push`() {
        val (repo, git) = setup(); val engine = PullRequestCreation(repo, runner, Api(repo, runner))
        git.git("switch", "-c", "upper", head.name)
        Files.writeString(repo.root.resolve("upper.txt"), "1"); git.git("add", "."); commit(git, "Upper")
        val stack = PrStack(4, "main", listOf(StackLayer(head.name, 1), StackLayer("upper", null)))
        val layer = LayerPullRequest(stack, "upper", head.name, listOf(1))
        fun problem() = engine.layerProblem(layer, Cancellation())
        assertContains(problem().orEmpty(), "isn't on GitHub")
        git.git("push", "origin", head.name); assertNull(problem())
        git.git("push", "origin", "upper")
        Files.writeString(repo.root.resolve("upper.txt"), "2"); git.git("add", "."); commit(git, "More")
        assertNull(problem(), "New commits on top are a normal push")
        git.git("-c", "commit.gpgsign=false", "commit", "--amend", "-m", "x"); git.git("reset", "--hard", "HEAD~1")
        git.git("-c", "commit.gpgsign=false", "commit", "--amend", "-m", "Rewritten")
        assertContains(problem().orEmpty(), "rewritten")
        git.git("push", "--force", "origin", "upper"); assertNull(problem())
        git.git("switch", head.name); git.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "unpushed")
        assertContains(problem().orEmpty(), "differs from GitHub")
    }
    @Test fun `commit filtering shows only that commit and loads files from its own revisions`() {
        val (repo, git) = setup(); val api = Api(repo, runner); val engine = PullRequestCreation(repo, runner, api)
        git.git("switch", head.name)
        val first = git.head()
        Files.writeString(repo.root.resolve("pricing.txt"), "pricing\n"); git.git("add", "."); commit(git, "Add pricing")
        val second = git.head()
        Files.writeString(repo.root.resolve("a file.txt"), "final\n"); git.git("rm", "new.txt"); git.git("add", "."); commit(git, "Remove temporary file")
        val third = git.head(); git.git("switch", "main")
        val preview = engine.preview(base, head, Cancellation())
        assertEquals(listOf(third, second, first), preview.commits.map { it.sha })
        assertTrue(preview.commits.all { it.author == "Test" && it.authoredAt.isNotBlank() })
        val firstView = engine.commitPreview(preview, first, Cancellation())
        assertEquals(setOf("a file.txt", "new.txt"), firstView.files.map { it.path }.toSet())
        assertEquals("new\n", engine.fileContent(firstView, firstView.files.single { it.path == "new.txt" }, false, Cancellation()))
        val secondView = engine.commitPreview(preview, second, Cancellation())
        assertEquals(listOf("pricing.txt"), secondView.files.map { it.path })
        val thirdView = engine.commitPreview(preview, third, Cancellation())
        val removed = thirdView.files.single { it.path == "new.txt" }
        assertEquals("removed", removed.status)
        assertEquals("new\n", engine.fileContent(thirdView, removed, true, Cancellation()))
        assertEquals("", engine.fileContent(thirdView, removed, false, Cancellation()))
        assertEquals(setOf("a file.txt", "pricing.txt"), preview.allChanges().files.map { it.path }.toSet())
        assertEquals(third, preview.allChanges().afterSha)
        assertNull(preview.allChanges().commit)
        assertFails { engine.commitPreview(preview, preview.baseSha, Cancellation()) }
        assertEquals("main", git.branch()); assertFalse(git.dirty()); assertTrue(api.calls.isEmpty())
    }
    @Test fun `merge commits use their first parent and empty commits show no files`() {
        val (repo, git) = setup(); val engine = PullRequestCreation(repo, runner, Api(repo, runner))
        git.git("switch", "-c", "side", "main")
        Files.writeString(repo.root.resolve("side.txt"), "side\n"); git.git("add", "."); commit(git, "Side change")
        git.git("switch", head.name); val firstParent = git.head()
        git.git("-c", "commit.gpgsign=false", "merge", "--no-ff", "side", "-m", "Merge side")
        val merge = git.head()
        git.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "No file changes")
        val empty = git.head()
        val preview = engine.preview(base, head, Cancellation())
        val merged = engine.commitPreview(preview, merge, Cancellation())
        assertEquals(firstParent, merged.beforeSha); assertEquals(listOf("side.txt"), merged.files.map { it.path })
        assertTrue(engine.commitPreview(preview, empty, Cancellation()).files.isEmpty())
    }
}
