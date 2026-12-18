package dev.prostacked.ui

import dev.prostacked.core.*
import java.util.UUID

internal data class ReviewCommentTarget(val path: String, val commit: String, val side: DiffSide, val line: Int,
                                        val requestId: String = UUID.randomUUID().toString(), val draftId: String? = null, val startLine: Int = line,
                                        val edit: Boolean = false)

/** An outdated thread still opens its file, but its old line must not be treated as a current location. */
internal fun reviewCommentTarget(snapshot: ReviewSnapshot, thread: ReviewThread): ReviewCommentTarget? =
    thread.line?.takeIf { it > 0 && !thread.outdated && snapshot.files.any { file -> file.path == thread.path } }
        ?.let { ReviewCommentTarget(thread.path, snapshot.pr.headSha, thread.side, it, startLine = thread.startLine?.coerceIn(1, it) ?: it) }

internal fun draftTarget(snapshot: ReviewSnapshot, draft: ReviewDraft): ReviewCommentTarget? {
    if (draft.pr != snapshot.pr.number || needsReviewRecheck(draft, snapshot)) return null
    val anchor = draft.anchor
    return if (anchor != null)
        ReviewCommentTarget(anchor.path, anchor.commit, anchor.side, anchor.endLine, draftId = draft.id, startLine = anchor.startLine)
    else snapshot.threads.firstOrNull { it.id == draft.threadId }?.let { reviewCommentTarget(snapshot, it)?.copy(draftId = draft.id) }
}
