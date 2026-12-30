package dev.prostacked.ui

/** Routine reads finish in place; user-requested changes get a completion balloon. */
internal fun operationCompletionTitle(label: String): String? = when (label) {
    "Publishing comment" -> "Comment published"
    "Publishing review" -> "Review published"
    "Requesting review" -> "Review requested"
    "Merging PR" -> "Pull request merge submitted"
    "Marking PR ready" -> "Pull request marked ready"
    "Closing PR" -> "Pull request closed"
    "Reopening PR" -> "Pull request reopened"
    "Creating PR" -> "Pull request created"
    "Generating PR description" -> "PR description generated"
    "Creating local stack" -> "Local stack created"
    "Creating stack" -> "Stack created"
    "Adding stack layer" -> "Stack layer added"
    "Publishing stack PRs" -> "Stack pull requests published"
    "Merging stack" -> "Stack merge submitted"
    "Push stack" -> "Stack push finished"
    "Sync stack" -> "Stack sync finished"
    "Rebase whole stack", "Rebase upstack", "Rebase downstack", "Rebase layers onto each other" -> "Stack rebase finished"
    "Continue rebase" -> "Rebase continuation finished"
    "Abort rebase" -> "Stack rebase aborted"
    "Unstack locally and on GitHub" -> "Unstack command finished"
    "Remove local stack tracking" -> "Local stack tracking removed"
    "Stack sync" -> "Stack synchronized"
    "Stack rebase" -> "Stack rebased"
    "Stack push" -> "Stack pushed"
    "Stack abort" -> "Stack rebase aborted"
    "Fixing feedback with AI" -> "AI changes are ready to inspect"
    "Undoing AI fix session" -> "AI changes undone"
    else -> if (label.startsWith("Checking out ")) "Checked out ${label.removePrefix("Checking out ")}" else null
}

internal data class AiReviewCompletion(val title: String, val detail: String)

internal fun followUpCompletion(repository: String, number: Int, addressed: Int, checked: Int, findings: Int): AiReviewCompletion = AiReviewCompletion(
    "AI follow-up complete — " + (if (checked == 0) "" else "$addressed of $checked addressed, ") +
        "$findings new ${if (findings == 1) "finding" else "findings"}",
    "$repository #$number · Nothing has been published or resolved on GitHub.")
internal fun aiReviewCompletion(repository: String, number: Int, findings: Int, incomplete: Boolean = false): AiReviewCompletion {
    require(findings >= 0)
    if (incomplete) return AiReviewCompletion("AI review incomplete",
        "$repository #$number · Some changed files could not be reviewed. " +
            if (findings == 0) "No draft comments were added; this is not a clean review of the entire PR."
            else "Saved $findings draft comments from the inspected files. Nothing has been published to GitHub.")
    return if (findings == 0) AiReviewCompletion("AI review complete — no issues found",
        "$repository #$number · No new issues were reported in the reviewed changes. No draft comments were added.")
    else AiReviewCompletion("AI review complete — $findings ${if (findings == 1) "finding" else "findings"}",
        "$repository #$number · Saved $findings ${if (findings == 1) "draft comment" else "draft comments"} for you to review. Nothing has been published to GitHub.")
}
