package dev.prostacked.core

import com.google.gson.JsonObject
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class MergePruningTest {
    @TempDir lateinit var root: Path
    private val token = Cancellation()
    private val layers = listOf(StackLayer("one", 1, "open"), StackLayer("two", 2, "open"))
    private lateinit var git: GitWorkspace
    private lateinit var cleanup: MergePruning
    private lateinit var tip: String
    private val merged = mutableSetOf<Int>()
    private var foreignCheckout = false
    private var owner = "acme/app"

    @BeforeEach fun setup() {
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                             timeout: java.time.Duration, onLine: (String) -> Unit): CommandResult {
                val result = super.run(root, arguments, input, cancellation, timeout, onLine)
                if (!foreignCheckout || arguments.take(3) != listOf("git", "worktree", "list")) return result
                return result.copy(stdout = result.stdout + "worktree $root/other\u0000HEAD $tip\u0000branch refs/heads/one\u0000\u0000")
            }
        }
        git = GitWorkspace(root, runner)
        git.git("init", "-b", "main")
        git.git("config", "user.name", "Test")
        git.git("config", "user.email", "test@example.invalid")
        commit()
        tip = git.head()
        layers.forEach { git.git("branch", it.branch) }
        val api = object : GitHubGateway(root, runner) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonObject {
                assertEquals("graphql", endpoint)
                val prs = JsonObject()
                for (layer in layers) prs.add("pr${layer.pr}", objectOf(
                    "headRefName" to layer.branch, "headRefOid" to tip,
                    "headRepository" to objectOf("nameWithOwner" to owner),
                    "state" to if (layer.pr in merged) "MERGED" else "OPEN"))
                return objectOf("data" to objectOf("repository" to prs))
            }
        }
        cleanup = MergePruning(Repository(root, "acme", "app"), git, api)
    }

    private fun commit() = git.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "work")

    @Test fun `partial stack merge keeps queued layers and only deletes confirmed local tips`() {
        git.git("switch", "two")
        git.git("update-ref", "refs/remotes/origin/one", tip)
        val plan = cleanup.preview(layers, "main", token)
        merged.add(1)
        cleanup.finish(plan, token)
        assertEquals(setOf("main", "two"), git.branches().toSet())
        assertEquals("two", git.branch())
        assertEquals(tip, git.git("rev-parse", "refs/remotes/origin/one"))
    }

    @Test fun `confirmed PR switches to the previewed base and deletes only the selected branch`() {
        git.git("switch", "one")
        val plan = cleanup.preview(layers.take(1), "main", token)
        assertEquals("one", plan.switchFrom)
        merged.addAll(listOf(1, 2))
        cleanup.finish(plan, token)
        assertEquals("main", git.branch())
        assertEquals(setOf("main", "two"), git.branches().toSet())
    }

    @Test fun `new commits and working tree edits prevent checkout and deletion`() {
        git.git("switch", "one")
        val plan = cleanup.preview(layers, "main", token)
        Files.writeString(root.resolve("untracked"), "do not lose")
        merged.add(1)
        cleanup.finish(plan, token)
        assertEquals("one", git.branch())
        Files.delete(root.resolve("untracked"))
        commit()
        val newTip = git.head()
        cleanup.finish(plan, token)
        assertEquals("one", git.branch())
        assertEquals(newTip, git.head())
    }

    @Test fun `a branch in another worktree is protected both at preview and after merging`() {
        val plan = cleanup.preview(layers, "main", token)
        foreignCheckout = true
        assertEquals(setOf("two"), cleanup.preview(layers, "main", token).preview.heads.keys)
        merged.addAll(listOf(1, 2))
        cleanup.finish(plan, token)
        assertEquals(setOf("main", "one"), git.branches().toSet())
    }

    @Test fun `forks changed heads and changed checkouts do not authorize deletion`() {
        owner = "fork/app"
        assertFalse(cleanup.preview(layers, "main", token).preview.allowed)
        owner = "acme/app"
        val plan = cleanup.preview(layers, "main", token)
        git.git("switch", "one")
        merged.add(1)
        cleanup.finish(plan, token)
        assertEquals("one", git.branch())
        merged.add(2)
        tip = "0".repeat(40)
        cleanup.finish(plan, token)
        assertEquals(setOf("main", "one", "two"), git.branches().toSet())
    }
}
