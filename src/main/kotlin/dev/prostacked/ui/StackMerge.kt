package dev.prostacked.ui

import dev.prostacked.core.PrStack
import dev.prostacked.core.StackDetails
import dev.prostacked.core.StackLayer

private fun StackLayer.isMerged() = state.equals("merged", true)

/** Merging through this PR merges everything that is left in the stack. */
internal fun lastUnmergedLayer(stack: PrStack, details: StackDetails?): StackLayer? =
    (details?.takeIf { it.stack == stack }?.layers?.map { it.layer } ?: stack.layers).lastOrNull { !it.isMerged() }

/** Why the whole stack can't merge yet, naming the lowest layer in the way. Null when every remaining layer is ready. */
internal fun mergeEntireStackBlocker(stack: PrStack, details: StackDetails?): String? {
    if (stack.locallyModified) return "push the stack first"
    if (details == null || details.stack != stack) return "loading stack details"
    if (details.rebaseInProgress) return "finish the rebase first"
    val last = lastUnmergedLayer(stack, details) ?: return "already merged"
    details.layers.firstOrNull { !it.layer.isMerged() && !it.isMergeable() }?.let { blocked ->
        val name = blocked.layer.pr?.let { "#$it" } ?: blocked.layer.branch
        return "$name: ${blocked.blockingReason().removeSuffix(".").let { if (it.startsWith("GitHub")) it else it.replaceFirstChar(Char::lowercase) }}"
    }
    return if (canMergeThrough(stack, details, last.pr)) null else "refresh the stack to check again"
}

/** Merging happens on GitHub, so the state of the local branches and checkout doesn't matter. */
internal fun WorkspaceState.mergeEntireStackBlocker(): String? {
    val current = stack ?: return "no stack open"
    return when {
        offline -> "reconnect first"
        busy -> "wait for the current operation"
        stackDetailsError != null -> "refresh the stack details first"
        hasPausedStackRebase(this) -> "finish the rebase first"
        else -> mergeEntireStackBlocker(current, stackDetails)
    }
}

internal fun WorkspaceState.canMergeUpTo(selected: Int?): Boolean = stack?.let {
    !busy && !offline && !hasPausedStackRebase(this) && stackDetailsError == null && canMergeThrough(it, stackDetails, selected)
} == true

internal fun unpushedMergeNote(branches: List<String>): String? = when (branches.size) {
    0 -> null
    1 -> "${branches.single()} has commits that aren't on GitHub. They won't be merged."
    else -> "${branches.size} branches have commits that aren't on GitHub: ${branches.joinToString()}. They won't be merged."
}

internal fun mergeEntireStackText(blocker: String?) = "Merge entire stack…" + blocker?.let { " ($it)" }.orEmpty()

/** Null when the selection would do the same as merging the entire stack. */
internal fun mergeUpToText(stack: PrStack, details: StackDetails?, selected: StackLayer?): String? = when {
    selected?.pr == null -> "Merge up to selected layer…"
    selected.pr == lastUnmergedLayer(stack, details)?.pr -> null
    else -> "Merge up to #${selected.pr}…"
}

internal data class StackMergeText(val title: String, val intent: String, val action: String)

internal fun stackMergeText(stack: PrStack, through: Int, remaining: Int, entire: Boolean): StackMergeText {
    val count = if (remaining == 1) "1 PR" else "$remaining PRs"
    val merged = remaining < stack.layers.indexOfFirst { it.pr == through } + 1
    return if (entire) StackMergeText("Merge entire stack", "Merge ${if (merged) "the remaining $count" else if (remaining == 1) count else "all $count"} into ${stack.base}.",
        if (remaining == 1) "Merge 1 PR" else "Merge all $count")
    else StackMergeText("Merge up to #$through", "Merge $count into ${stack.base}, up to and including #$through. The layers above stay open.", "Merge $count")
}
