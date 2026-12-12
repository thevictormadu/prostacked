package dev.prostacked.ui

import dev.prostacked.core.mergeBlockedReason

internal fun WorkspaceState.mergeActionBlockedReason(): String? = when {
    snapshot == null -> "Open a pull request first."
    busy -> "Wait for the current operation to finish."
    offline -> "Reconnect to GitHub to check merge requirements."
    branch != snapshot.pr.head -> "Check out this pull request's branch first."
    else -> snapshot.pr.mergeBlockedReason() ?: when {
        snapshot.checks.any { it.conclusion in setOf("failure", "timed_out", "error", "cancelled", "action_required", "startup_failure", "stale") } -> "Checks are failing."
        snapshot.checks.any { it.status !in setOf("completed", "success", "failure", "error") } -> "Checks have not finished."
        else -> null
    }
}
