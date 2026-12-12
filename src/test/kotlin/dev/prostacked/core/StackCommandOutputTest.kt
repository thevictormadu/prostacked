package dev.prostacked.core

import org.junit.jupiter.api.Test
import kotlin.test.*

class StackCommandOutputTest {
    @Test fun `retain stderr emitted on successful commands`() {
        assertEquals("Pushed\nSkipped merged layer", CommandResult(0, "Pushed\n", "Skipped merged layer\n").checkedStackOutput("Push"))
    }
    @Test fun `exit zero refusals cannot trigger success notifications`() {
        for (message in listOf("Refusing to push diverged branches", "error: push rejected", "Push was refused", "Unable to rebase")) {
            val error = assertFailsWith<StackCommandDeclined> { CommandResult(0, "", message).checkedStackOutput("Push") }
            assertTrue(error.message.orEmpty().contains(message))
        }
    }
    @Test fun `normal no op and recovery output are not mistaken for failures`() {
        for (message in listOf("No conflicts found", "Nothing to push", "Aborted rebase", "Skipped merged branch"))
            assertEquals(message, CommandResult(0, message, "").checkedStackOutput("Stack"))
    }
    @Test fun `nonzero command preserves original failure`() {
        val error = assertFailsWith<IllegalStateException> { CommandResult(1, "", "Authentication required").checkedStackOutput("Push") }
        assertTrue(error.message.orEmpty().contains("Authentication required"))
    }
}
