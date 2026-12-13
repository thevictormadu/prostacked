package dev.prostacked.ui

import dev.prostacked.core.PrStack
import dev.prostacked.core.PullRequest

internal data class InboxGroup(val stack: PrStack, val visible: List<PullRequest>) {
    val title: String get() = stack.number?.let { "Stack #$it" } ?: "Stack on ${stack.base}"
    val countLabel: String get() = "${visible.size} of ${stack.layers.count { it.pr != null }} PRs"
    val label: String get() = "$title · $countLabel"
}

/** Filter first. A group takes the position of its first match and orders its members base to tip. */
internal fun groupInbox(filtered: List<PullRequest>, stacks: List<PrStack>): List<InboxGroup> {
    val byNumber = filtered.associateBy { it.number }
    val used = mutableSetOf<Int>()
    return stacks.mapNotNull { stack ->
        val visible = stack.layers.mapNotNull { byNumber[it.pr] }.filter { used.add(it.number) }
        if (visible.isEmpty()) null else InboxGroup(stack, visible)
    }
}

internal fun orderInbox(filtered: List<PullRequest>, groups: Map<Int, InboxGroup>): List<PullRequest> = buildList {
    val shown = mutableSetOf<PrStack>()
    for (pr in filtered) {
        val group = groups[pr.number]
        if (group == null) add(pr)
        else if (shown.add(group.stack)) addAll(group.visible)
    }
}
