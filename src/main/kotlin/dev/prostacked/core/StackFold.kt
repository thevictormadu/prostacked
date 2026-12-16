package dev.prostacked.core

internal enum class StackFold(val label: String) {
    DOWN("Fold into layer below…"),
    ABOVE("Fold all layers above into selected…");

    // The stack is stored bottom first. Never include the trunk in a fold.
    fun plan(stack: PrStack, selected: String?): StackFoldPlan? {
        val index = stack.layers.indexOfFirst { it.branch == selected }
        if (index < 0 || stack.layers.any { it.state == "merged" }) return null
        val target = if (this == DOWN) index - 1 else index
        val end = if (this == DOWN) index else stack.layers.lastIndex
        if (target < 0 || target >= end) return null
        val combined = stack.layers.slice(target..end)
        if (combined.any { !canSetStackReadiness(it) }) return null
        val edits = stack.layers.mapIndexedNotNull { i, layer ->
            when (i) {
                target -> StackEditLayer(layer.branch, combined.map { it.branch })
                in target + 1..end -> null
                else -> StackEditLayer(layer.branch, listOf(layer.branch))
            }
        }
        return StackFoldPlan(combined, edits)
    }
}

internal data class StackFoldPlan(val combined: List<StackLayer>, val edits: List<StackEditLayer>) {
    val target get() = combined.first()
}
