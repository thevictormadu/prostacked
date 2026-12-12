package dev.prostacked.core

/** Branch names are case-sensitive, repository names are not. Draft PRs are open PRs too. */
fun existingOpenPullRequest(pulls: List<PullRequest>, repository: String, head: String, base: String): PullRequest? =
    pulls.firstOrNull { it.state == "open" && it.head == head && it.base == base && it.headRepository.equals(repository, ignoreCase = true) }

class ExistingPullRequestException(val pullRequest: PullRequest) : IllegalStateException(
    "A pull request already exists: #${pullRequest.number} (${pullRequest.head} → ${pullRequest.base}).")
