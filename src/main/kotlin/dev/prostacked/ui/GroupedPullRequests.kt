package dev.prostacked.ui

import dev.prostacked.core.PrStack
import dev.prostacked.core.PullRequest

internal enum class InboxType(val label: String) {
    ALL("All"), PULLS("Pull requests"), STACKS("Stacks");
    fun grouped(preference: Boolean) = this == STACKS || (this == ALL && preference)
}

internal data class InboxGroup(val stack: PrStack, val visible: List<PullRequest>) {
    val key get() = stack.number?.toString() ?: stack.layers.joinToString(" ") { it.branch }
    val title: String get() = stack.number?.let { "Stack #$it" } ?: "Stack on ${stack.base}"
    val countLabel: String get() = "${visible.size} of ${stack.layers.count { it.pr != null }} PRs"
    val label: String get() = "$title · $countLabel"
}

/** Filter first. A group takes the position of its first match and orders its members tip to base, like the stack view. */
internal fun groupInbox(filtered: List<PullRequest>, stacks: List<PrStack>): List<InboxGroup> {
    val byNumber = filtered.associateBy { it.number }
    val used = mutableSetOf<Int>()
    return stacks.mapNotNull { stack ->
        val visible = stack.layers.mapNotNull { byNumber[it.pr] }.filter { used.add(it.number) }.asReversed()
        if (visible.isEmpty()) null else InboxGroup(stack, visible)
    }
}

internal fun orderInbox(filtered: List<PullRequest>, groups: Map<Int, InboxGroup>, collapsed: Set<String> = emptySet()): List<PullRequest> = buildList {
    val shown = mutableSetOf<PrStack>()
    for (pr in filtered) {
        val group = groups[pr.number]
        if (group == null) add(pr)
        else if (shown.add(group.stack)) addAll(if (group.key in collapsed) group.visible.take(1) else group.visible)
    }
}
