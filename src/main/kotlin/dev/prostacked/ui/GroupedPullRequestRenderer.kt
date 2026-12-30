package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import java.awt.*
import javax.swing.*

internal fun stackHeaderHeight(font: Font) = JBLabel().getFontMetrics(font).height + JBUI.scale(12)

/** The collapse chevron leads the header, as in IDE trees; the stack link starts after it. */
internal fun stackHeaderLinkX() = JBUI.scale(8) + AllIcons.General.ChevronDown.iconWidth + JBUI.scale(4)

internal fun stackHeaderLinkHit(group: InboxGroup?, pr: PullRequest, point: Point, bounds: Rectangle, font: Font): Boolean {
    if (group == null || group.visible.firstOrNull()?.number != pr.number || !bounds.contains(point)) return false
    val metrics = JBLabel().getFontMetrics(font)
    return point.y - bounds.y in JBUI.scale(6) until JBUI.scale(6) + metrics.height &&
        point.x - bounds.x in stackHeaderLinkX() until stackHeaderLinkX() + metrics.stringWidth(group.title)
}

/** The whole header row, including the chevron and count. A collapsed group shows nothing but its header. */
internal fun stackHeaderHit(group: InboxGroup?, pr: PullRequest, point: Point, bounds: Rectangle, font: Font, collapsed: Boolean): Boolean =
    group != null && group.visible.firstOrNull()?.number == pr.number && bounds.contains(point) &&
        (collapsed || point.y - bounds.y < stackHeaderHeight(font))

internal class GroupedPullRequestRenderer(worktree: (PullRequest) -> String? = { null }, private val collapsed: (InboxGroup) -> Boolean = { false },
                                          private val current: (PullRequest) -> Boolean = { false }, private val groups: () -> Map<Int, InboxGroup>) : ListCellRenderer<PullRequest> {
    private val prRenderer = PullRequestCellRenderer(worktree, current)
    override fun getListCellRendererComponent(list: JList<out PullRequest>, pr: PullRequest, index: Int, selected: Boolean, focus: Boolean): Component {
        val cell = prRenderer.getListCellRendererComponent(list, pr, index, selected, focus)
        val group = groups()[pr.number] ?: return cell
        val first = group.visible.firstOrNull()?.number == pr.number
        val last = group.visible.lastOrNull()?.number == pr.number
        return JPanel(BorderLayout()).apply {
            background = list.background
            if (last) border = JBUI.Borders.emptyBottom(8)
            if (first) add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                background = list.background
                border = JBUI.Borders.empty(6, 8)
                preferredSize = Dimension(0, stackHeaderHeight(list.font))
                add(JBLabel(if (collapsed(group)) AllIcons.General.ChevronRight else AllIcons.General.ChevronDown).apply {
                    border = JBUI.Borders.emptyRight(4)
                })
                add(ActionLink(group.title).apply {
                    font = list.font
                    toolTipText = "Open ${group.title} in a new tab"
                })
                add(JBLabel(" · ${group.countLabel}").apply {
                    font = JBFont.create(list.font, false).lessOn(1f)
                    foreground = ProStackedColors.mutedText
                })
                // The marked row is hidden while the group is collapsed.
                if (collapsed(group) && group.visible.any(current)) add(currentBranchLabel(JBFont.create(list.font, false).lessOn(1f), ProStackedColors.mutedText).apply {
                    border = JBUI.Borders.emptyLeft(8)
                    toolTipText = "This stack contains the checked-out branch"
                })
            }, BorderLayout.NORTH)
            if (!collapsed(group)) add(object : JPanel(BorderLayout()) {
                init {
                    background = list.background
                    border = JBUI.Borders.emptyLeft(20)
                    add(cell)
                }
                override fun paintComponent(g: Graphics) {
                    super.paintComponent(g)
                    g.color = ProStackedColors.componentBorder
                    g.fillRect(JBUI.scale(12), 0, JBUI.scale(2), height)
                }
            })
            getAccessibleContext().accessibleName = "${group.label}, ${cell.accessibleContext.accessibleName}. Alt Enter opens the stack."
        }
    }
}
