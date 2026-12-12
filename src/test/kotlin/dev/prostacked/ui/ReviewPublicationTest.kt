package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class ReviewPublicationTest {
    private fun draft(state: DraftState = DraftState.DRAFT) = ReviewDraft(account = "me", repo = "acme/app", pr = 1,
        kind = DraftKind.INLINE, body = "Check the null input", aiGenerated = true, state = state,
        anchor = LineAnchor("head", "app.kt", DiffSide.RIGHT, 1, 1))

    @Test fun `confirmed review includes drafts and preserves retry receipts`() {
        val draft = draft()
        val failed = draft(DraftState.FAILED).copy(remoteId = "receipt", error = "Response lost")
        val pending = draft(DraftState.PUBLISHING)
        val comments = listOf(draft, draft(DraftState.READY), failed, pending)
        assertNull(reviewPublicationProblem(comments, "head"))
        val prepared = prepareReviewPublication(comments)
        assertEquals(DraftState.READY, prepared.first().state)
        assertEquals(draft.id, prepared.first().id)
        assertEquals(DraftState.DRAFT, draft.state)
        assertEquals(failed, prepared[2])
        assertEquals(pending, prepared[3])
    }

    @Test fun `stale anchors empty bodies and duplicate summaries prevent bulk publication`() {
        assertNotNull(reviewPublicationProblem(listOf(draft()), "new-head"))
        assertNotNull(reviewPublicationProblem(listOf(draft(DraftState.NEEDS_RECHECK)), "head"))
        assertNotNull(reviewPublicationProblem(listOf(draft().copy(body = " ")), "head"))
        assertNotNull(reviewPublicationProblem(List(2) { draft().copy(kind = DraftKind.REVIEW, anchor = null) }, "head"))
        assertNull(reviewPublicationProblem(listOf(draft().copy(kind = DraftKind.GENERAL, anchor = null)), "new-head"))
    }
}
