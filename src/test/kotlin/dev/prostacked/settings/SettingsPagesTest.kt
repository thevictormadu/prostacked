package dev.prostacked.settings

import dev.prostacked.core.*
import java.nio.file.Path
import java.time.Duration
import javax.swing.SwingUtilities
import kotlin.test.*

class SettingsPagesTest {
    @Test fun `each review page saves only its own preferences`() {
        SwingUtilities.invokeAndWait {
            val saved = ReviewPreferences(scope = "All issues in changed files", security = false, naming = "camelCase", maxParameters = 9)
            val review = AiReviewConfigurable().apply { build(); load(saved) }
            val conventions = CodeConventionsConfigurable().apply { build(); load(saved) }
            assertEquals(saved, review.edit(saved.copy()))
            assertEquals(saved, conventions.edit(saved.copy()))
            val other = ReviewPreferences(customInstructions = "other page", maxParameters = 2)
            val edited = review.edit(other)
            assertEquals("All issues in changed files", edited.scope)
            assertFalse(edited.security)
            assertEquals(2, edited.maxParameters)
            assertEquals("other page", edited.customInstructions)
            assertEquals("camelCase", conventions.edit(other).naming)
            assertTrue(conventions.edit(other).security)
        }
    }

    @Test fun `connection check separates required gaps from optional tools`() {
        val runner = object : ProcessRunner({ emptyMap() }) {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit) =
                when (arguments.take(2)) {
                    listOf("git", "--version") -> CommandResult(0, "git version 2.47.0\n", "")
                    listOf("gh", "--version") -> CommandResult(0, "gh version 2.80.0\n", "")
                    listOf("gh", "api") -> CommandResult(1, "", "not logged in")
                    else -> CommandResult(1, "", "missing")
                }
        }
        val results = checkConnection(runner, Path.of("."), repository = false, provider = AiProvider.COPILOT)
        assertEquals(listOf("Git", "GitHub CLI", "GitHub account", "Stacks", "Copilot"), results.map { it.label })
        assertEquals("git version 2.47.0", results[0].detail)
        assertTrue(results[2].let { !it.ready && !it.optional && it.detail.contains("gh auth login") })
        assertTrue(results.drop(3).all { !it.ready && it.optional })
    }
}
