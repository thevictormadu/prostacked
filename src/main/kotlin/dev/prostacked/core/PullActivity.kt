package dev.prostacked.core

enum class PullActivityKind(val title: String) {
    REVIEW_REQUESTED("Review requested"),
    APPROVED("Pull request approved"),
    CHANGES_REQUESTED("Changes requested"),
    CHECKS_FAILED("Checks failed"),
}

data class PullActivity(val kind: PullActivityKind, val pr: PullRequest)

/**
 * Changes between two refreshes that need the signed-in user's attention.
 * An empty [before] list is the first load, which only establishes the baseline.
 */
fun pullActivity(account: String, before: List<PullRequest>, after: List<PullRequest>): List<PullActivity> {
    if (account.isBlank() || before.isEmpty()) return emptyList()
    val previous = before.associateBy { it.number }
    return after.filter { it.state == "open" }.flatMap { pr ->
        val old = previous[pr.number]
        val mine = pr.author.equals(account, true)
        buildList {
            fun requested(p: PullRequest?) = p?.requestedReviewers.orEmpty().any { it.equals(account, true) }
            if (!mine && requested(pr) && !requested(old)) add(PullActivity(PullActivityKind.REVIEW_REQUESTED, pr))
            if (mine && old != null) {
                if (pr.reviewDecision != old.reviewDecision) when (pr.reviewDecision) {
                    "APPROVED" -> add(PullActivity(PullActivityKind.APPROVED, pr))
                    "CHANGES_REQUESTED" -> add(PullActivity(PullActivityKind.CHANGES_REQUESTED, pr))
                }
                val failed = setOf("FAILURE", "ERROR")
                if (pr.checksStatus in failed && old.checksStatus !in failed && !pr.onlyOptionalCheckIssues)
                    add(PullActivity(PullActivityKind.CHECKS_FAILED, pr))
            }
        }
    }
}
