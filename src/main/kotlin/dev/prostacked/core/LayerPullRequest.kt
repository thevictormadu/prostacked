package dev.prostacked.core

/** A PR for one unpublished stack layer, or the reason it can't be created yet. */
data class LayerPullRequest(val stack: PrStack, val head: String, val base: String, val lowerPulls: List<Int>, val blocker: String? = null)

/**
 * PRs are published bottom up, because each one needs the layer below on GitHub as its base.
 * [pulls] covers PRs created moments ago that the stack doesn't list yet. Returns null when [branch] already has a PR.
 */
fun layerPullRequest(stack: PrStack, details: StackDetails?, branch: String, pulls: List<PullRequest>, repository: String): LayerPullRequest? {
    val layers = details?.takeIf { it.stack == stack }?.layers?.map { it.layer } ?: stack.layers
    val index = layers.indexOfFirst { it.branch == branch }
    if (index < 0) return null
    fun number(layer: StackLayer) = layer.pr ?: pulls.firstOrNull {
        it.head == layer.branch && it.state.equals("open", true) && it.headRepository.equals(repository, true)
    }?.number
    if (number(layers[index]) != null) return null
    val lower = layers.take(index).filterNot { it.state.equals("merged", true) }
    val parent = lower.lastOrNull()
    val row = details?.takeIf { it.stack == stack }?.layers?.getOrNull(index)
    val blocker = when {
        stack.locallyModified -> "push the modified stack first"
        details?.needsRepair == true -> "repair the stack first"
        lower.any { number(it) == null } -> "publish the layer below first"
        lower.any { it.state.equals("closed", true) } -> "a lower pull request is closed"
        layers.drop(index + 1).any { number(it) != null } -> "use Push stack for a layer below published ones"
        parent != null && row?.needsRebase == true -> "rebase first"
        else -> null
    }
    return LayerPullRequest(stack, branch, parent?.branch ?: stack.base, lower.mapNotNull(::number), blocker)
}

/** Lists every active PR in order. `gh stack link` skips those already in the stack, so an earlier failed link heals too. */
internal fun stackLinkCommand(target: LayerPullRequest, created: Int): List<String>? {
    val numbers = (target.lowerPulls + created).map(Int::toString)
    val stack = target.stack
    return when {
        stack.number != null -> listOf("gh", "stack", "link", stack.number.toString()) + numbers
        numbers.size > 1 -> listOf("gh", "stack", "link", "--base", stack.base) + numbers
        else -> null // A stack on GitHub needs at least two PRs.
    }
}
