package dev.prostacked.ui

import dev.prostacked.core.*

/** The explicit publication preview is the approval step for drafts, including AI comments. */
internal fun reviewPublicationProblem(drafts: List<ReviewDraft>, headSha: String): String? = when {
    drafts.any { it.state == DraftState.NEEDS_RECHECK || it.anchor?.commit?.let { sha -> sha != headSha } == true } ->
        "Some comments refer to an older version of this PR. Recheck their locations before publishing the review."
    drafts.any { it.body.isBlank() } -> "A comment is empty. Edit or delete it before publishing the review."
    drafts.count { it.kind == DraftKind.REVIEW } > 1 -> "Keep one review summary before publishing the review."
    else -> null
}

internal fun prepareReviewPublication(drafts: List<ReviewDraft>): List<ReviewDraft> =
    drafts.map { if (it.state == DraftState.DRAFT) it.ready() else it }
