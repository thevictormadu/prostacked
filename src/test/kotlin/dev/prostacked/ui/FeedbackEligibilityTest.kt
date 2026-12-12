package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class FeedbackEligibilityTest {
    @Test fun `bulk analysis skips outdated threads regardless of resolution and requires published comments`() {
        val comment = ReviewComment(1, "id", "reviewer", "Feedback", "", "")
        val thread = ReviewThread("thread", "file.kt", 1, null, DiffSide.RIGHT, false, false, listOf(comment), true, true)
        for (resolved in listOf(false, true)) {
            assertTrue(thread.copy(resolved = resolved).eligibleForBulkAnalysis)
            assertFalse(thread.copy(resolved = resolved, outdated = true).eligibleForBulkAnalysis)
        }
        assertFalse(thread.copy(comments = emptyList()).eligibleForBulkAnalysis)
    }
}
