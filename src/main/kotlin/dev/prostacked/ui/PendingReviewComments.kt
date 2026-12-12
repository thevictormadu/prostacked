package dev.prostacked.ui

import dev.prostacked.core.*

/** Outdated drafts remain recoverable, but are not counted as comments on the current revision. */
internal fun needsReviewRecheck(draft: ReviewDraft, snapshot: ReviewSnapshot): Boolean =
    draft.state == DraftState.NEEDS_RECHECK || when (draft.kind) {
        DraftKind.INLINE -> draft.anchor?.let { anchor ->
            anchor.commit != snapshot.pr.headSha || snapshot.files.none { it.path == anchor.path }
        } ?: true
        DraftKind.REPLY -> snapshot.threads.none { it.id == draft.threadId && it.comments.any { comment -> comment.id == draft.replyTo } }
        else -> false
    }

internal data class PendingReviewComments(val current: Int, val recheck: Int, val general: Int, val summaries: Int) {
    val text: String get() = if (recheck == 0) "$current" else "$current · $recheck to recheck"
    val total get() = current + recheck + summaries
    val description: String get() = buildString {
        append("$current unpublished comments on this PR")
        if (general > 0) append(" ($general in the PR discussion)")
        if (recheck > 0) append("; $recheck older or detached drafts need rechecking")
        if (summaries > 0) append("; $summaries review summary")
        append(". Open Submit review to see all drafts.")
    }
}

internal fun pendingReviewComments(snapshot: ReviewSnapshot, drafts: List<ReviewDraft>): PendingReviewComments {
    val unpublished = drafts.filter { it.pr == snapshot.pr.number && it.state != DraftState.PUBLISHED }.distinctBy { it.id }
    val comments = unpublished.filter { it.kind != DraftKind.REVIEW }
    val recheck = comments.count { needsReviewRecheck(it, snapshot) }
    return PendingReviewComments(comments.size - recheck, recheck,
        comments.count { it.kind == DraftKind.GENERAL }, unpublished.count { it.kind == DraftKind.REVIEW })
}
