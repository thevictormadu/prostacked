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

/** Unresolved current threads and private drafts, in changed-file order and then line, for next/previous comment. */
internal fun commentStops(snapshot: ReviewSnapshot, drafts: List<ReviewDraft>): List<ReviewCommentTarget> {
    val order = fileOrder(snapshot)
    val threads = snapshot.threads.filter { !it.resolved }.mapNotNull { reviewCommentTarget(snapshot, it) }
    val own = currentDrafts(snapshot, drafts).mapNotNull { draftTarget(snapshot, it) }
    return (threads + own).filter { it.path in order }
        .distinctBy { Triple(it.path, it.side, it.line) }
        .sortedWith(compareBy({ order.getValue(it.path) }, { it.line }, { it.side }))
}

/**
 * The comment after or before the current position. With only a file selected, Next starts at that file's first comment
 * and Previous goes to the comment before the file; with nothing selected they go to the first or last comment.
 */
internal fun adjacentComment(snapshot: ReviewSnapshot, stops: List<ReviewCommentTarget>, path: String?, current: ReviewCommentTarget?, delta: Int): ReviewCommentTarget? {
    val order = fileOrder(snapshot)
    val selected = path ?: current?.path
    val file = order[selected] ?: return if (delta > 0) stops.firstOrNull() else stops.lastOrNull()
    fun key(t: ReviewCommentTarget) = Triple(order.getValue(t.path), t.line, t.side.ordinal)
    val here = if (current != null && current.path == selected) key(current) else Triple(file, -1, -1)
    val comparator = compareBy<Triple<Int, Int, Int>>({ it.first }, { it.second }, { it.third })
    return if (delta > 0) stops.firstOrNull { comparator.compare(key(it), here) > 0 }
    else stops.lastOrNull { comparator.compare(key(it), here) < 0 }
}

private fun fileOrder(snapshot: ReviewSnapshot) =
    DiffFileNavigation(snapshot.files, null).files.withIndex().associate { it.value.path to it.index }
