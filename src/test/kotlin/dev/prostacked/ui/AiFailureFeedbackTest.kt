package dev.prostacked.ui

import dev.prostacked.core.AiProvider
import org.junit.jupiter.api.Test
import kotlin.test.*

class AiFailureFeedbackTest {
    @Test fun `interactive CLI errors are distinguished from normal code discussion`() {
        assertEquals("Error: model example is unavailable", terminalAiError("Starting session\n■ Error: model example is unavailable"))
        assertEquals("Authentication failed: sign in again", terminalAiError("Authentication failed: sign in again"))
        assertNull(terminalAiError("Review error handling in this method.\nNo problems found."))
    }
    @Test fun `missing CLI provides installation guidance and errors retain provider detail`() {
        for (provider in AiProvider.entries) {
            val missing = aiFailureFeedback(provider, "${provider.executable} was not found. Install it.")
            assertTrue(missing.install)
            assertContains(missing.detail, "${provider.executable} login")
            val model = aiFailureFeedback(provider, "Model sample not found for your account")
            assertFalse(model.install); assertContains(model.detail, "Model sample not found")
            assertContains(model.title, provider.label)
        }
    }
}
