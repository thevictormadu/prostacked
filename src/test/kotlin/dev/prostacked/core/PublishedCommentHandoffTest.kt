package dev.prostacked.core

import org.junit.jupiter.api.Test
import kotlin.test.*

class PublishedCommentHandoffTest {
    private val pr = PullRequest(1, "Test", "", "me", "feature", "main", "head", "base", "open", false, "", "id", "acme/app")
    private val snapshot = ReviewSnapshot(pr, emptyList(), emptyList(), emptyList(), emptyList(), "head")
    private val draft = ReviewDraft(account = "me", repo = "acme/app", pr = 1, kind = DraftKind.INLINE,
        body = "Please validate input", state = DraftState.PUBLISHED, remoteId = "100",
        anchor = LineAnchor("head", "file.kt", DiffSide.RIGHT, 2, 2))
    private fun comment(value: ReviewDraft) = ReviewComment(100, "id", "me", value.publishedBody, "", "")
    @Test fun `confirmed publication remains visible through stale or failed refreshes`() {
        assertTrue(needsLocalReviewCard(draft, snapshot))
        assertTrue(needsLocalReviewCard(draft.copy(state = DraftState.FAILED), snapshot))
        assertTrue(needsLocalReviewCard(draft.copy(state = DraftState.PUBLISHING), snapshot))
    }
    @Test fun `inline receipt hands over only to its matching GitHub comment`() {
        val thread = ReviewThread("thread", "file.kt", 2, null, DiffSide.RIGHT, false, false, listOf(comment(draft)))
        assertFalse(needsLocalReviewCard(draft, snapshot.copy(threads = listOf(thread))))
        assertTrue(needsLocalReviewCard(draft, snapshot.copy(threads = listOf(thread.copy(comments = listOf(comment(draft).copy(author = "other")))))))
        assertFalse(needsLocalReviewCard(draft.copy(kind = DraftKind.REPLY), snapshot.copy(threads = listOf(thread))))
    }
    @Test fun `general discussion and review summary receipts wait for their own representation`() {
        val general = draft.copy(kind = DraftKind.GENERAL, anchor = null)
        assertTrue(needsLocalReviewCard(general, snapshot))
        assertFalse(needsLocalReviewCard(general, snapshot.copy(conversation = listOf(comment(general)))))
        val review = draft.copy(kind = DraftKind.REVIEW, anchor = null)
        val activity = PullRequestActivity("100", "reviewed", "me", "", "Reviewed", review.publishedBody)
        assertFalse(needsLocalReviewCard(review, snapshot.copy(activity = listOf(activity))))
    }
}
