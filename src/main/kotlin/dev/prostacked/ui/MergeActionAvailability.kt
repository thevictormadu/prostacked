package dev.prostacked.ui

import dev.prostacked.core.mergeBlockedReason

/** Menus hide descriptions of disabled items, so the most common blockers also appear in the item text. */
internal fun mergeMenuText(reason: String?): String = when (reason) {
    null -> "Merge pull request…"
    "Required reviews are still outstanding." -> "Merge pull request… (approval required)"
    "Reviewers have requested changes." -> "Merge pull request… (changes requested)"
    "Checks are failing." -> "Merge pull request… (checks failing)"
    "Checks have not finished." -> "Merge pull request… (checks pending)"
    "Resolve merge conflicts first." -> "Merge pull request… (conflicts)"
    else -> "Merge pull request…"
}

internal fun WorkspaceState.mergeActionBlockedReason(): String? = when {
    snapshot == null -> "Open a pull request first."
    busy -> "Wait for the current operation to finish."
    offline -> "Reconnect to GitHub to check merge requirements."
    stacks.any { stack -> stack.locallyModified && stack.layers.any { it.pr == snapshot.pr.number } } ->
        "Push the modified stack before merging it."
    stacks.any { stack -> stack.layers.any { it.pr == snapshot.pr.number } && stack.layers.none { it.branch == branch } } ->
        "Check out a layer of this stack before merging it."
    snapshot.pr.onlyOptionalCheckIssues -> snapshot.pr.mergeBlockedReason()
    else -> snapshot.pr.mergeBlockedReason() ?: when {
        snapshot.checks.any { it.conclusion in setOf("failure", "timed_out", "error", "cancelled", "action_required", "startup_failure", "stale") } -> "Checks are failing."
        snapshot.checks.any { it.status !in setOf("completed", "success", "failure", "error") } -> "Checks have not finished."
        else -> null
    }
}
