package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class MergeReadinessTest {
    @TempDir lateinit var temp: Path
    private val repo = Repository(Path.of("."), "acme", "app")
    private val ready = PullRequest(7, "Title", "", "alex", "feature", "main", "head", "base", "open", false,
        "", "NODE", repo.slug, mergeable = "clean", reviewDecision = "APPROVED", checksStatus = "SUCCESS")

    @Test fun `merge needs confirmed readiness even with green checks and approved reviews`() {
        assertNull(ready.mergeBlockedReason())
        // Repositories without required checks or reviews can still be confirmed CLEAN by GitHub.
        assertNull(ready.copy(checksStatus = "", reviewDecision = "").mergeBlockedReason())
        listOf("blocked", "dirty", "behind", "unknown", "unstable", "has_hooks", "mergeable", "", "new_state").forEach {
            assertNotNull(ready.copy(mergeable = it).mergeBlockedReason(), it)
        }
        listOf(ready.copy(draft = true), ready.copy(state = "closed"), ready.copy(state = "merged"),
            ready.copy(reviewDecision = "CHANGES_REQUESTED"), ready.copy(reviewDecision = "REVIEW_REQUIRED"),
            ready.copy(checksStatus = "PENDING"), ready.copy(checksStatus = "ERROR"), ready.copy(checksStatus = "FAILURE")).forEach {
            assertNotNull(it.mergeBlockedReason())
        }
    }

    @Test fun `single PR loads authoritative readiness for the same commit and fails closed on incomplete data`() {
        var response = objectOf("headRefOid" to "head", "mergeStateStatus" to "BLOCKED", "reviewDecision" to "REVIEW_REQUIRED")
        var unavailable = false
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                if (endpoint != "graphql") return objectOf("number" to 7, "state" to "open", "mergeable_state" to "clean",
                    "head" to objectOf("sha" to "head"))
                assertContains(body!!.str("query"), "mergeable mergeStateStatus")
                if (unavailable) error("GraphQL unavailable")
                return objectOf("data" to objectOf("repository" to objectOf("pullRequest" to response)))
            }
        }
        assertEquals("blocked", api.pull(repo, 7).mergeable)
        assertEquals("REVIEW_REQUIRED", api.pull(repo, 7).reviewDecision)
        response = objectOf("headRefOid" to "head", "mergeStateStatus" to "CLEAN")
        assertNull(api.pull(repo, 7).mergeBlockedReason())
        response.addProperty("mergeable", "CONFLICTING")
        val conflict = api.pull(repo, 7)
        assertTrue(conflict.hasConflicts)
        assertEquals("Resolve merge conflicts first.", conflict.mergeBlockedReason())
        assertFalse(conflict.copy(state = "merged").hasConflicts)
        response.addProperty("headRefOid", "new-head")
        assertEquals("unknown", api.pull(repo, 7).mergeable)
        unavailable = true
        assertEquals("unknown", api.pull(repo, 7).mergeable)
    }

    @Test fun `merge rechecks protections and pins the reviewed head without bypassing GitHub`() {
        val commands = mutableListOf<List<String>>()
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                commands.add(arguments)
                return CommandResult(0, "Merged", "")
            }
        }
        var current = ready.copy(mergeable = "blocked")
        val api = object : GitHubGateway(repo.root, runner) {
            override fun pull(repo: Repository, number: Int) = current
        }
        assertFailsWith<IllegalStateException> { api.merge(repo, ready, "squash") }
        current = ready.copy(headSha = "new-head")
        assertFailsWith<IllegalStateException> { api.merge(repo, ready, "squash") }
        assertTrue(commands.isEmpty())
        current = ready
        api.merge(repo, ready, "squash")
        assertEquals(listOf("gh", "pr", "merge", "7", "--repo", "acme/app", "--squash", "--match-head-commit", "head"), commands.single())
    }

    @Test fun `stack merge refuses a blocked lower layer before invoking merge`() {
        val commands = mutableListOf<List<String>>()
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() == "git") return CommandResult(0, temp.toString(), "")
                commands.add(arguments)
                return CommandResult(0, "Merged", "")
            }
        }
        var lower = ready.copy(number = 6, mergeable = "blocked")
        val visited = mutableListOf<Int>()
        val api = object : GitHubGateway(temp, runner) {
            override fun pull(repo: Repository, number: Int): PullRequest {
                visited.add(number)
                return if (number == 6) lower else ready
            }
        }
        val gateway = StackGateway(repo.copy(root = temp), runner, api)
        val stack = PrStack(1, "main", listOf(StackLayer("lower", 6), StackLayer("feature", 7), StackLayer("upper", 8)))
        assertFailsWith<IllegalStateException> { gateway.mergeThrough(stack, 7, Cancellation()) }
        assertTrue(commands.isEmpty())
        lower = lower.copy(state = "merged")
        visited.clear()
        gateway.mergeThrough(stack, 7, Cancellation())
        assertEquals(listOf(6, 7), visited)
        assertEquals(listOf("gh", "stack", "merge", "7", "--merge-method", "squash", "--yes"), commands.single())
    }
}
