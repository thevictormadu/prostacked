package dev.prostacked.core

enum class PullRequestState(val label: String) { OPEN("Open"), DRAFT("Draft"), CLOSED("Closed"), MERGED("Merged"), ALL("All") }
enum class PullRequestReview(val label: String) {
    ALL("Any review"), REQUESTED("Requested from me"), APPROVED("Approved"), CHANGES_REQUESTED("Changes requested"),
    AWAITING("Awaiting review"), FAILING("Checks failing"), READY("Ready to merge"), ATTENTION("Needs my attention")
}
enum class PullRequestSort(val label: String) {
    UPDATED("Recently updated"), NEWEST("Newest first"), OLDEST("Oldest first"), COMMENTS("Most commented")
}

data class PullRequestFilter(
    val query: String = "", val state: PullRequestState = PullRequestState.OPEN,
    val author: String? = null, val label: String? = null, val assignee: String? = null,
    val review: PullRequestReview = PullRequestReview.ALL, val sort: PullRequestSort = PullRequestSort.UPDATED,
) {
    val needsClosedPullRequests get() = state in setOf(PullRequestState.ALL, PullRequestState.CLOSED, PullRequestState.MERGED)

    fun apply(pulls: List<PullRequest>, account: String): List<PullRequest> {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter(String::isNotBlank)
        val filtered = pulls.filter { pr ->
            val searchable = "#${pr.number} ${pr.title} ${pr.head} ${pr.author}".lowercase()
            words.all { it in searchable } &&
                (author == null || pr.author == author) &&
                (label == null || label in pr.labels.orEmpty()) &&
                (assignee == null || assignee in pr.assignees.orEmpty()) &&
                when (state) {
                    PullRequestState.ALL -> true
                    PullRequestState.DRAFT -> pr.state == "open" && pr.draft
                    else -> pr.state == state.name.lowercase()
                } && when (review) {
                    PullRequestReview.ALL -> true
                    PullRequestReview.REQUESTED -> account in pr.requestedReviewers
                    PullRequestReview.APPROVED -> pr.reviewDecision == "APPROVED"
                    PullRequestReview.CHANGES_REQUESTED -> pr.reviewDecision == "CHANGES_REQUESTED"
                    PullRequestReview.AWAITING -> pr.reviewDecision == "REVIEW_REQUIRED" && !pr.draft && pr.state == "open"
                    PullRequestReview.FAILING -> pr.checksStatus in setOf("FAILURE", "ERROR")
                    PullRequestReview.READY -> pr.state == "open" && !pr.draft && pr.reviewDecision == "APPROVED" && pr.checksStatus == "SUCCESS"
                    PullRequestReview.ATTENTION -> pr.state == "open" && (account in pr.requestedReviewers ||
                        pr.author == account && (pr.checksStatus in setOf("FAILURE", "ERROR") || pr.reviewDecision == "CHANGES_REQUESTED"))
                }
        }
        return when (sort) {
            PullRequestSort.UPDATED -> filtered.sortedByDescending { it.updatedAt.orEmpty() }
            PullRequestSort.NEWEST -> filtered.sortedWith(compareByDescending<PullRequest> { it.createdAt.orEmpty() }.thenByDescending { it.number })
            PullRequestSort.OLDEST -> filtered.sortedWith(compareBy<PullRequest> { it.createdAt.orEmpty() }.thenBy { it.number })
            PullRequestSort.COMMENTS -> filtered.sortedByDescending { it.commentCount ?: -1 }
        }
    }
}
