package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*

internal fun StackLayerDetails.mergeBlocker() = mergeRequirement(mergeState, reviewDecision, checks, onlyOptionalCheckIssues)

internal fun StackLayerDetails.badgeState(): String = when {
    layer.state in setOf("merged", "closed") -> layer.state
    layer.pr == null -> "local"
    draft == true || mergeState == "DRAFT" -> "draft"
    mergeBlocker() != null -> "not ready"
    layer.state == "open" && draft == false && mergeState.confirmedMergeState() ->
        if (onlyOptionalCheckIssues && checks.hasFailedChecks()) "unstable" else "ready"
    else -> "open"
}

private fun String.isMergeableBadge() = this == "ready" || this == "unstable"

internal fun canMergeThrough(stack: PrStack, details: StackDetails?, selected: Int?): Boolean {
    if (stack.locallyModified || selected == null || details?.stack != stack || details.rebaseInProgress || details.needsRepair) return false
    val index = stack.layers.indexOfFirst { it.pr == selected }
    if (index < 0) return false
    return stack.layers.take(index + 1).all { layer ->
        val current = details.layers.firstOrNull { it.layer.branch == layer.branch && it.layer.pr == layer.pr }
        val badge = current?.badgeState() ?: return@all false
        badge.isMergeableBadge() || (layer.pr != selected && badge == "merged")
    }
}

internal fun stackNodeColor(badge: String): Color = when (badge) {
    "unstable" -> ProStackedColors.unstableForeground
    "ready" -> ProStackedColors.stackReadyNode
    "blocked downstack" -> ProStackedColors.stackBlockedNode
    "not ready" -> ProStackedColors.attentionForeground
    else -> ProStackedColors.stackIdleNode
}

internal data class StackDisplayRow(val branch: String, val details: StackLayerDetails? = null, val base: Boolean = false,
                                   val head: Boolean = false, val first: Boolean = false, val last: Boolean = false,
                                   val downstackBlocker: String? = null, val mergedCount: Int = 0,
                                   val expanded: Boolean = false) {
    val badge get() = when {
        base -> "base"
        downstackBlocker != null -> "blocked downstack"
        else -> details?.badgeState() ?: "local"
    }
}

private fun StackLayerDetails.blockingDescription(): String {
    val name = layer.pr?.let { "PR #$it" } ?: layer.branch
    val reason = when (badgeState()) {
        "draft" -> "Still a draft."
        "closed" -> "Closed without merging."
        "local" -> "No pull request yet."
        else -> mergeBlocker() ?: "Merge readiness is unknown."
    }
    return "Blocked by $name — $reason"
}

internal fun stackDisplayRows(stack: PrStack, details: StackDetails?, current: String): List<StackDisplayRow> {
    val byBranch = details?.layers.orEmpty().associateBy { it.layer.branch }
    var blocker: String? = null
    // Walk from the base so every dependent points to the first layer that needs attention.
    val rows = stack.layers.mapIndexed { index, layer ->
        val detail = byBranch[layer.branch]?.takeIf { it.layer.pr == layer.pr } ?: StackLayerDetails(layer)
        val status = detail.badgeState()
        if (blocker == null && !status.isMergeableBadge() && status != "merged") blocker = detail.blockingDescription()
        StackDisplayRow(layer.branch, detail, head = layer.branch == current, first = index == stack.layers.lastIndex,
            downstackBlocker = blocker.takeIf { status.isMergeableBadge() })
    }
    return rows.asReversed() + StackDisplayRow(stack.base, base = true, head = stack.base == current, last = true)
}

/** Group adjacent merged layers only in the overview. Keep the branch order and readiness calculation intact. */
internal fun stackOverviewRows(rows: List<StackDisplayRow>, expandedGroups: Set<String>): List<StackDisplayRow> = buildList {
    var index = 0
    while (index < rows.size) {
        val row = rows[index]
        if (row.badge != "merged") {
            add(row)
            index++
            continue
        }
        val start = index
        while (index < rows.size && rows[index].badge == "merged") index++
        // A colon cannot occur in a Git branch. Key the group by its lowest layer across refreshes.
        val key = ":merged:" + rows[index - 1].branch
        val expanded = key in expandedGroups
        add(StackDisplayRow(key, first = row.first, mergedCount = index - start, expanded = expanded))
        if (expanded) rows.subList(start, index).forEach { add(it.copy(first = false)) }
    }
}

internal class StackLayerRenderer : ListCellRenderer<StackDisplayRow> {
    override fun getListCellRendererComponent(list: JList<out StackDisplayRow>, value: StackDisplayRow, index: Int, selected: Boolean, focus: Boolean): Component {
        val foreground = if (selected) list.selectionForeground else list.foreground
        val detail = value.details
        val badge = value.badge
        val smallFont = JBFont.create(list.font, false).asPlain().lessOn(2f)
        val nodeX = JBUI.scale(6)
        val nodeY = JBUI.scale(8) + list.getFontMetrics(list.font).height / 2
        return object : JPanel(BorderLayout(JBUI.scale(4), 0)) {
            override fun getToolTipText(event: java.awt.event.MouseEvent): String? {
                if (value.head && event.point.distance(insets.left + nodeX.toDouble(), nodeY.toDouble()) <= JBUI.scale(7))
                    return "Currently checked out"
                return super.getToolTipText(event)
            }
        }.apply {
            isOpaque = true; background = if (selected) list.selectionBackground else list.background
            border = JBUI.Borders.empty(0, 4, 0, 10)
            add(object : JComponent() {
                init { preferredSize = JBUI.size(15, 1) }
                override fun paintComponent(g: Graphics) {
                    val copy = g.create() as Graphics2D
                    copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    val x = nodeX; val y = nodeY
                    copy.color = ProStackedColors.stackLine
                    if (!value.first) copy.drawLine(x, 0, x, y)
                    if (!value.last) copy.drawLine(x, y, x, height)
                    copy.color = stackNodeColor(badge)
                    val outer = JBUI.scale(4); val inner = JBUI.scale(3)
                    if (value.base) copy.fillRect(x - outer, y - outer, outer * 2, outer * 2)
                    else if (value.head) copy.fillOval(x - outer, y - outer, outer * 2, outer * 2)
                    else { copy.stroke = BasicStroke(JBUI.scale(2).toFloat()); copy.drawOval(x - inner, y - inner, inner * 2, inner * 2) }
                    copy.dispose()
                }
            }, BorderLayout.WEST)
            if (value.mergedCount > 0) {
                val text = if (value.mergedCount == 1) "1 merged layer" else "${value.mergedCount} merged layers"
                val arrow = if (value.expanded) AllIcons.General.ChevronDown else AllIcons.General.ChevronRight
                add(JBLabel(text, arrow, SwingConstants.LEADING).apply {
                    this.foreground = foreground
                    border = JBUI.Borders.empty(8, 0)
                })
                toolTipText = if (value.expanded) "Collapse merged layers" else "Show merged layers"
                return@apply
            }
            val labels = JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(4))).apply {
                isOpaque = false; border = JBUI.Borders.empty(8, 0, 10, 0)
                add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    detail?.layer?.pr?.let { number ->
                        add(JBLabel("#$number").apply {
                            this.foreground = JBColor.GRAY
                            font = smallFont
                        }, BorderLayout.WEST)
                    }
                    add(JBLabel(value.branch).apply { this.foreground = foreground; font = JBFont.create(list.font, false).asBold(); putClientProperty("html.disable", true) })
                    add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
                        isOpaque = false
                        if (detail?.hasConflicts == true) add(PullRequestStateBadge().apply {
                            setState("conflicts", list.font)
                        })
                        if (detail?.repairReason != null || detail?.needsRebase == true) add(JBLabel(if (detail.repairReason != null) "Needs repair" else "Needs rebase").apply {
                            this.foreground = ProStackedColors.attentionForeground; font = JBFont.create(list.font, false).lessOn(2f)
                        })
                        add(PullRequestStateBadge().apply {
                            setState(badge, list.font)
                            border = JBUI.Borders.empty(0, 4)
                        })
                    }, BorderLayout.EAST)
                })
                if (!value.base) {
                    add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                        isOpaque = false
                        add(JBLabel(detail?.layer?.title.orEmpty().ifBlank {
                            if (detail?.layer?.pr == null) "Local branch · no pull request" else "Pull request #${detail.layer.pr}"
                        }).apply {
                            this.foreground = JBColor.GRAY
                            font = smallFont
                            putClientProperty("html.disable", true)
                        })
                        if (detail?.layer?.pr != null) add(StackChecksBadge(detail.checks, list.font), BorderLayout.EAST)
                    })
                    add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                        isOpaque = false
                        add(JPanel().apply {
                            isOpaque = false
                            layout = BoxLayout(this, BoxLayout.X_AXIS)
                            fun stat(text: String, color: Color) = JBLabel(text).apply {
                                this.foreground = color
                                font = smallFont
                                maximumSize = preferredSize
                            }
                            val muted = if (selected) list.selectionForeground else JBColor.GRAY
                            add(stat(detail?.counts?.text(compact = true) ?: "Counts unavailable", muted).apply {
                                minimumSize = Dimension(0, preferredSize.height)
                            })
                            if (detail?.additions != null || detail?.deletions != null) add(stat(" · ", muted))
                            detail?.additions?.let { add(stat("+$it", ProStackedColors.successForeground)) }
                            if (detail?.additions != null && detail.deletions != null) add(Box.createHorizontalStrut(JBUI.scale(4)))
                            detail?.deletions?.let { add(stat("−$it", ProStackedColors.failureForeground)) }
                        })
                    })
                }
            }
            add(labels)
            preferredSize = Dimension(0, labels.preferredSize.height)
            val checkHint = when {
                badge == "unstable" -> " · $UNSTABLE_HINT"
                detail?.onlyOptionalCheckIssues == true -> " · ${detail.checks.optionalCheckMessage()}"
                else -> ""
            }
            toolTipText = value.downstackBlocker ?: (value.branch + checkHint + (if (badge == "not ready") " · ${detail?.mergeBlocker()}" else "") + if (detail?.repairReason != null) " · ${detail.repairReason}" else if (detail?.needsRebase == true) " · Behind its local parent or last-fetched remote base" else "")
        }
    }
}
