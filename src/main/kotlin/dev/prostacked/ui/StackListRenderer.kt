package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PrStack
import java.awt.*
import javax.swing.*

internal fun filterStacks(stacks: List<PrStack>, query: String): List<PrStack> {
    val text = query.trim()
    return stacks.filter { stack -> text.isEmpty() || listOf(stack.number?.toString().orEmpty(), stack.base,
        *stack.layers.flatMap { listOf(it.branch, it.title, it.pr?.toString().orEmpty()) }.toTypedArray()).any { it.contains(text.removePrefix("#"), true) } }
}
internal class StackListRenderer(private val branch: () -> String) : ListCellRenderer<PrStack> {
    override fun getListCellRendererComponent(list: JList<out PrStack>, value: PrStack, index: Int, selected: Boolean, focus: Boolean): Component =
        JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(4))).apply {
            border = JBUI.Borders.empty(9, 12); background = if (selected) list.selectionBackground else list.background
            add(JBLabel(value.layers.lastOrNull()?.title?.takeIf { it.isNotBlank() } ?: value.layers.lastOrNull()?.branch ?: "Empty stack").apply {
                foreground = if (selected) list.selectionForeground else list.foreground; font = list.font.deriveFont(Font.BOLD); putClientProperty("html.disable", true)
            })
            add(JBLabel("${value.number?.let { "#$it · " }.orEmpty()}${value.layers.size} layers on ${value.base}").apply {
                foreground = JBColor.GRAY; font = list.font.deriveFont(list.font.size2D - 1); putClientProperty("html.disable", true)
            }, BorderLayout.SOUTH)
            if (value.layers.any { it.branch == branch() }) add(PullRequestStateBadge().apply { setState("HEAD", list.font) }, BorderLayout.EAST)
        }
}
