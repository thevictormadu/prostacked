package dev.prostacked.core

internal fun String.isConflict() = equals("dirty", true) || equals("conflicting", true)
internal val PullRequest.hasConflicts get() = state == "open" && mergeable.isConflict()

/** A conflict-free diff alone is not enough: GitHub must also report satisfied merge requirements. */
fun PullRequest.mergeBlockedReason(): String? = when {
    state != "open" -> "This pull request is ${state.ifBlank { "not open" }}."
    draft -> "Mark this draft pull request ready for review first."
    else -> mergeRequirement(mergeable, reviewDecision, checksStatus, onlyOptionalCheckIssues)
        ?: if (mergeable.confirmedMergeState()) null else "GitHub has not confirmed merge readiness. Refresh to check again."
}

internal fun String.confirmedMergeState() = equals("clean", true) || equals("unstable", true)

internal fun mergeRequirement(mergeable: String, reviewDecision: String, checksStatus: String, onlyOptionalCheckIssues: Boolean): String? = when {
    mergeable.isConflict() -> "Resolve merge conflicts first."
    reviewDecision == "CHANGES_REQUESTED" -> "Reviewers have requested changes."
    reviewDecision == "REVIEW_REQUIRED" -> "Required reviews are still outstanding."
    !onlyOptionalCheckIssues && checksStatus in setOf("FAILURE", "ERROR") -> "Checks are failing."
    !onlyOptionalCheckIssues && checksStatus in setOf("PENDING", "EXPECTED") -> "Checks have not finished."
    else -> when (mergeable.lowercase()) {
        "clean" -> null
        "behind" -> "Update the branch with the latest base branch changes."
        "blocked" -> "GitHub reports unmet merge requirements or branch protections."
        "unstable" -> if (onlyOptionalCheckIssues && checksStatus.hasCheckIssues()) null else "Checks have not all passed."
        "has_hooks" -> "GitHub still requires repository hooks to be satisfied."
        else -> null
    }
}
