package dev.prostacked.core

/** Keep a confirmed publication visible until its GitHub representation is in the current snapshot. */
fun needsLocalReviewCard(draft: ReviewDraft, snapshot: ReviewSnapshot): Boolean {
    if (draft.state != DraftState.PUBLISHED) return true
    fun matches(comment: ReviewComment) = comment.author == draft.account && draft.marker in comment.body
    val arrived = when (draft.kind) {
        DraftKind.INLINE, DraftKind.REPLY -> snapshot.threads.any { thread -> thread.comments.any(::matches) }
        DraftKind.GENERAL -> snapshot.conversation.any(::matches)
        DraftKind.REVIEW -> snapshot.activity.orEmpty().any { it.author == draft.account && draft.marker in it.body }
    }
    return !arrived
}
