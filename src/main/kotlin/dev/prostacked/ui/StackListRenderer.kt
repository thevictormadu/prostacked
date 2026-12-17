package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PrStack
import dev.prostacked.core.PullRequest
import dev.prostacked.core.StackDetails
import java.awt.*
import javax.swing.*

internal fun filterStacks(stacks: List<PrStack>, query: String): List<PrStack> {
    val text = query.trim().replace(Regex("""(?i)^stack\s*#(?=\d)"""), "#")
    return stacks.filter { stack -> text.isEmpty() || listOf(stack.number?.toString().orEmpty(), stack.base,
        *stack.layers.flatMap { listOf(it.branch, it.title, it.pr?.toString().orEmpty()) }.toTypedArray()).any { it.contains(text.removePrefix("#"), true) } }
}
internal data class StackStatusBadge(val label: String, val tooltip: String, val warning: Boolean = false)

internal fun stackStatusBadge(stack: PrStack, pulls: List<PullRequest>, details: StackDetails? = null): StackStatusBadge? =
    stackStatusBadges(stack, pulls, details).firstOrNull()

internal fun stackStatusBadges(stack: PrStack, pulls: List<PullRequest>, details: StackDetails? = null): List<StackStatusBadge> {
    val byNumber = pulls.associateBy { it.number }
    val active = stack.layers.filter { layer ->
        (layer.pr?.let(byNumber::get)?.state ?: layer.state).lowercase() !in setOf("merged", "closed")
    }
    val knownDetails = details?.takeIf { it.stack == stack }?.layers.orEmpty().associateBy { it.layer.branch }
    fun badge(label: String, layers: List<dev.prostacked.core.StackLayer>, warning: Boolean = false): StackStatusBadge? =
        layers.takeIf { it.isNotEmpty() }?.let {
            StackStatusBadge(label, "$label · ${it.size} of ${active.size} active layers: " +
                it.joinToString { layer -> "${layer.branch}${layer.pr?.let { number -> " (#$number)" }.orEmpty()}" }, warning)
        }
    return listOfNotNull(badge("Checks failing", active.filter {
        (it.pr?.let(byNumber::get)?.checksStatus?.takeIf(String::isNotBlank)
            ?: knownDetails[it.branch]?.checks.orEmpty()).uppercase() in setOf("FAILURE", "ERROR")
    }), badge("Changes requested", active.filter {
        it.pr?.let(byNumber::get)?.reviewDecision == "CHANGES_REQUESTED"
    }, true), badge("Needs sync", active.filter {
        it.pr?.let(byNumber::get)?.mergeable.equals("behind", true) || knownDetails[it.branch]?.needsRebase == true
    }, true))
}

internal class StackListRenderer(
    private val pulls: () -> List<PullRequest> = { emptyList() },
    private val details: () -> StackDetails? = { null },
    private val branch: () -> String,
) : ListCellRenderer<PrStack> {
    override fun getListCellRendererComponent(list: JList<out PrStack>, value: PrStack, index: Int, selected: Boolean, focus: Boolean): Component =
        JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(4))).apply {
            border = JBUI.Borders.empty(9, 12); background = if (selected) list.selectionBackground else list.background
            add(JBLabel(value.layers.lastOrNull()?.title?.takeIf { it.isNotBlank() } ?: value.layers.lastOrNull()?.branch ?: "Empty stack").apply {
                foreground = if (selected) list.selectionForeground else list.foreground; font = JBFont.create(list.font, false).asBold(); putClientProperty("html.disable", true)
            })
            add(JBLabel("${value.number?.let { "Stack #$it · " }.orEmpty()}${value.layers.size} layers on ${value.base}").apply {
                foreground = JBColor.GRAY; font = JBFont.create(list.font, false).lessOn(1f); putClientProperty("html.disable", true)
            }, BorderLayout.SOUTH)
            val status = stackStatusBadge(value, pulls(), details())
            val current = value.layers.any { it.branch == branch() }
            toolTipText = listOfNotNull(if (current) "Current stack · contains ${branch()}" else null, status?.tooltip).joinToString(" — ").takeIf { it.isNotEmpty() }
            add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                if (current) add(PullRequestStateBadge().apply {
                    setState("Current", list.font)
                    text = "Current"
                })
                status?.let { badge ->
                    add(PullRequestStateBadge().apply {
                        setState(if (badge.warning) "warning" else "closed", list.font)
                        text = badge.label
                        toolTipText = badge.tooltip
                    })
                }
            }, BorderLayout.EAST)
        }
}
