package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class CheckoutPullTest {
    @TempDir lateinit var root: Path
    private val gh = mutableListOf<List<String>>()
    private val runner = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
            if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
            gh.add(arguments)
            // gh names a fork's default branch after its owner instead of touching yours.
            return super.run(root, listOf("git", "switch", "-c", "someone/main"), input, cancellation, timeout, onLine)
        }
    }
    private fun pull(head: String, repository: String) = PullRequest(5, "Title", "", "alex", head, "main", "head", "base", "open", false, "", "", repository)

    @Test fun `inbox checkout switches to your branch but never confuses it with a fork's`() {
        val git = GitWorkspace(root, runner); val repo = Repository(root, "acme", "app")
        git.git("init", "-b", "main"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(root.resolve("file.txt"), "base\n"); git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "base")
        git.git("branch", "feature")

        assertEquals("feature", git.checkoutPull(pull("feature", "acme/app"), repo, Cancellation()))
        assertTrue(gh.isEmpty(), "A local branch keeps its unpushed commits")
        Files.writeString(root.resolve("file.txt"), "edited\n")
        assertEquals("feature", git.checkoutPull(pull("feature", "acme/app"), repo, Cancellation()), "Already there: local edits don't matter")
        assertFailsWith<IllegalStateException> { git.checkoutPull(pull("main", "acme/app"), repo, Cancellation()) }
        assertEquals("feature", git.branch())
        git.git("checkout", "--", "file.txt")

        assertEquals("someone/main", git.checkoutPull(pull("main", "someone/app"), repo, Cancellation()))
        assertEquals(listOf("gh", "pr", "checkout", "5", "--repo", "acme/app"), gh.single())
    }
}
