package dev.prostacked.core

/** A conflict-free diff alone is not enough: GitHub must also report satisfied merge requirements. */
fun PullRequest.mergeBlockedReason(): String? = when {
    state != "open" -> "This pull request is ${state.ifBlank { "not open" }}."
    draft -> "Mark this draft pull request ready for review first."
    else -> mergeRequirement(mergeable, reviewDecision, checksStatus)
        ?: if (mergeable.equals("clean", true)) null else "GitHub has not confirmed merge readiness. Refresh to check again."
}

internal fun mergeRequirement(mergeable: String?, reviewDecision: String?, checksStatus: String?): String? = when {
    reviewDecision == "CHANGES_REQUESTED" -> "Reviewers have requested changes."
    reviewDecision == "REVIEW_REQUIRED" -> "Required reviews are still outstanding."
    checksStatus in setOf("FAILURE", "ERROR") -> "Checks are failing."
    checksStatus in setOf("PENDING", "EXPECTED") -> "Checks have not finished."
    else -> when (mergeable.orEmpty().lowercase()) {
        "clean" -> null
        "dirty", "conflicting" -> "Resolve merge conflicts first."
        "behind" -> "Update the branch with the latest base branch changes."
        "blocked" -> "GitHub reports unmet merge requirements or branch protections."
        "unstable" -> "Checks have not all passed."
        "has_hooks" -> "GitHub still requires repository hooks to be satisfied."
        else -> null
    }
}
