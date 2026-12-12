package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class ReviewPreferencesTest {
    @TempDir lateinit var temp: Path
    @Test fun `executable overrides are dynamic and preserve spaces`() {
        val tool = temp.resolve("my cli"); Files.writeString(tool, "#!/bin/sh\nexit 0\n"); tool.toFile().setExecutable(true)
        var overrides = mapOf("gh" to tool.toString())
        val runner = ProcessRunner { overrides }
        assertEquals(tool.toString(), runner.executable("gh"))
        overrides = mapOf("gh" to temp.resolve("missing").toString())
        assertFailsWith<IllegalArgumentException> { runner.executable("gh") }
        overrides = mapOf("gh" to temp.toString())
        assertFailsWith<IllegalArgumentException> { runner.executable("gh") }
    }
    @Test fun `policy distinguishes guidance from measured gates and supports disabled limits`() {
        val prompt = ReviewPreferences(architecture = "Feature-based / vertical slices", maxParameters = 0, boundaries = "Billing cannot import web controllers").prompt()
        assertContains(prompt, "Billing cannot import web controllers")
        assertContains(prompt, "Feature-based / vertical slices")
        assertFalse(prompt.contains("parameters per function:"))
        assertContains(prompt, "not CodeScene defaults")
        assertFails { ReviewPreferences(maxNesting = -1).validate() }
        assertFails { CopilotOptions(timeoutMinutes = 0).validate() }
    }
    @Test fun `review passes project guidance model and timeout while keeping read-only tools`() {
        val git = GitWorkspace(temp, ProcessRunner())
        git.git("init", "-b", "main"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(temp.resolve("a.txt"), "new\n"); git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "fixture")
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "copilot") return super.run(root, arguments, input, cancellation, timeout, onLine)
                assertContains(input!!, "Architecture: Layered")
                assertContains(input, "Do not log invoice content")
                assertEquals("configured-model", arguments[arguments.indexOf("--model") + 1])
                assertEquals("view,grep,glob,bash", arguments[arguments.indexOf("--available-tools") + 1])
                assertEquals(Duration.ofMinutes(7), timeout)
                assertFalse(arguments.contains("--allow-all"))
                return CommandResult(0, """{"inspectedFiles":["a.txt"],"findings":[]}""", "")
            }
        }
        val pr = PullRequest(1, "Test", "", "me", "main", "main", git.head(), git.head(), "open", false, "", "ID", "acme/app")
        val snapshot = ReviewSnapshot(pr, listOf(ChangedFile("a.txt", null, "added", 1, 0, "@@ -0,0 +1 @@\n+new")), emptyList(), emptyList(), emptyList(), git.head())
        val result = CopilotRunner(temp, runner, temp.resolve("receipt.json"),
            ReviewPreferences(architecture = "Layered", customInstructions = "Do not log invoice content"),
            CopilotOptions(model = "configured-model", timeoutMinutes = 7)).review(snapshot, "me", Repository(temp, "acme", "app", "origin"), Cancellation()) {}
        assertTrue(result.isEmpty())
    }
}
