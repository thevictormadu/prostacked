package dev.prostacked.ui

import dev.prostacked.core.*
import java.util.UUID

internal data class ReviewCommentTarget(val path: String, val commit: String, val side: DiffSide, val line: Int,
                                        val requestId: String = UUID.randomUUID().toString())

/** An outdated thread still opens its file, but its old line must not be treated as a current location. */
internal fun reviewCommentTarget(snapshot: ReviewSnapshot, thread: ReviewThread): ReviewCommentTarget? =
    thread.line?.takeIf { it > 0 && !thread.outdated && snapshot.files.any { file -> file.path == thread.path } }
        ?.let { ReviewCommentTarget(thread.path, snapshot.pr.headSha, thread.side, it) }
