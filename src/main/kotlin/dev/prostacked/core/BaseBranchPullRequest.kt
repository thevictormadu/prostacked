package dev.prostacked.core

/** Prefer the active review when a branch has also been used by older pull requests. */
internal fun baseBranchPullRequest(repository: String, branch: String, currentPr: Int, pulls: List<PullRequest>): PullRequest? =
    pulls.filter { it.number != currentPr && it.head == branch && it.headRepository.equals(repository, ignoreCase = true) }
        .sortedWith(compareByDescending<PullRequest> { it.state == "open" }
            .thenByDescending { it.updatedAt.orEmpty() }.thenByDescending { it.number })
        .firstOrNull()
