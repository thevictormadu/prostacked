package dev.prostacked.ui

import org.junit.jupiter.api.Test
import kotlin.test.*

class IncompleteReviewFeedbackTest {
    @Test fun `partial review with no findings does not claim a clean review`() {
        val result = aiReviewCompletion("acme/app", 57, 0, incomplete = true)
        assertEquals("AI review incomplete", result.title)
        assertContains(result.detail, "not a clean review of the entire PR")
        assertFalse(result.detail.contains("No new issues"))
    }
}
