package dev.prostacked.core

internal fun canSuggestStack(repo: String, pr: PullRequest, parent: PullRequest?, stacks: List<PrStack>): Boolean =
    parent != null && pr.state == "open" && parent.state == "open" && pr.number != parent.number &&
        pr.base == parent.head && pr.headRepository.equals(repo, true) && parent.headRepository.equals(repo, true) &&
        stacks.none { stack -> stack.layers.any { it.pr == pr.number || it.pr == parent.number } }

/** Resolve every ancestor from GitHub before asking the user to confirm the ordered stack. */
internal fun stackPullChain(repo: String, pr: PullRequest, lookup: (PullRequest) -> PullRequest?): List<PullRequest> {
    val chain = mutableListOf(pr)
    while (true) {
        val parent = lookup(chain.first())?.takeIf { it.state == "open" } ?: break
        require(parent.headRepository.equals(repo, true) && parent.head == chain.first().base) { "The base PR belongs to another repository or branch." }
        require(chain.none { it.number == parent.number }) { "These PRs contain a circular branch dependency." }
        chain.add(0, parent)
    }
    require(chain.size > 1) { "This PR no longer targets another open pull request." }
    return chain
}
