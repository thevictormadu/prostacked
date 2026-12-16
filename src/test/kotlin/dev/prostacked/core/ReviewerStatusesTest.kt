package dev.prostacked.core

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ReviewerStatusesTest {
    private fun review(id: Int, author: String, state: String) = objectOf(
        "id" to id, "user" to objectOf("login" to author), "state" to state,
        "submitted_at" to "2026-12-14T12:00:00Z")

    @Test fun `comments preserve approval and newer decisions replace previous decisions`() {
        val result = reviewerStatuses(listOf(
            review(3, "alex", "COMMENTED"), review(1, "alex", "CHANGES_REQUESTED"),
            review(2, "alex", "APPROVED"), review(4, "copilot[bot]", "COMMENTED"),
            review(5, "pending", "PENDING")))
        assertEquals(listOf(ReviewerStatus("alex", "APPROVED"), ReviewerStatus("copilot[bot]", "COMMENTED")), result)
    }

    @Test fun `dismissal cannot resurrect an older approval`() {
        assertEquals(listOf(ReviewerStatus("alex", "DISMISSED")), reviewerStatuses(listOf(
            review(1, "alex", "APPROVED"), review(2, "alex", "DISMISSED"))))
        assertEquals(emptyList(), reviewerStatuses(emptyList()))
    }
}
