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

internal fun StackLayerDetails.isMergeable() = badgeState().isMergeableBadge()
private fun String.isMergeableBadge() = this == "ready" || this == "unstable"

internal fun canMergeThrough(stack: PrStack, details: StackDetails?, selected: Int?): Boolean {
    if (stack.locallyModified || selected == null || details?.stack != stack || details.rebaseInProgress) return false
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
    return "Blocked by $name — ${blockingReason()}"
}

internal fun StackLayerDetails.blockingReason(): String = when (badgeState()) {
    "draft" -> "Still a draft."
    "closed" -> "Closed without merging."
    "local" -> "No pull request yet."
    else -> mergeBlocker() ?: "GitHub is still checking, refresh to try again."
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

internal data class LayerStatus(val kind: MergeIndicator, val explanation: String)

internal fun checksDescription(status: String): String = when (status.uppercase()) {
    "SUCCESS" -> "Checks passed"
    "FAILURE", "ERROR" -> "Checks failed"
    "PENDING", "EXPECTED" -> "Checks pending"
    else -> "Checks unavailable or not configured"
}

/** The inbox's readiness mark for a layer; badges cover drafts, merged, closed and local branches. */
internal fun StackDisplayRow.status(): LayerStatus? {
    val detail = details ?: return null
    if (base || mergedCount > 0 || detail.layer.pr == null) return null
    val failing = detail.checks.uppercase() in setOf("FAILURE", "ERROR")
    val pending = detail.checks.uppercase() in setOf("PENDING", "EXPECTED")
    return when (badge) {
        "blocked downstack" -> LayerStatus(MergeIndicator.WAITING, requireNotNull(downstackBlocker))
        "unstable" -> LayerStatus(MergeIndicator.READY, UNSTABLE_HINT)
        "ready" -> LayerStatus(MergeIndicator.READY, listOf("Ready to merge",
            if (detail.onlyOptionalCheckIssues) detail.checks.optionalCheckMessage() else checksDescription(detail.checks)).joinToString(" · "))
        "draft" -> if (failing) LayerStatus(MergeIndicator.BLOCKED, "Draft · Checks failed") else null
        "not ready" -> {
            val problems = buildList {
                if (detail.resolvedLocally) add("Conflicts resolved locally; push to update GitHub") else if (detail.hasConflicts) add("Merge conflicts")
                if (detail.reviewDecision == "CHANGES_REQUESTED") add("Reviewers requested changes")
                if (failing && !detail.onlyOptionalCheckIssues) add("Checks are failing")
                if (detail.mergeState.equals("behind", true)) add("Branch is behind its base")
            }
            val waiting = buildList {
                if (pending && !detail.onlyOptionalCheckIssues) add("Checks pending")
                if (detail.reviewDecision == "REVIEW_REQUIRED") add("Required approval pending")
            }
            when {
                problems.isNotEmpty() -> LayerStatus(MergeIndicator.BLOCKED, (problems + waiting).joinToString(" · "))
                waiting.isNotEmpty() -> LayerStatus(MergeIndicator.WAITING, waiting.joinToString(" · "))
                else -> LayerStatus(MergeIndicator.BLOCKED, detail.mergeBlocker()?.removeSuffix(".") ?: "Not ready to merge")
            }
        }
        else -> null
    }
}

/** Header summary: how much of the stack can merge, without zero-value noise. */
internal fun stackSummary(stack: PrStack, details: StackDetails?, rows: List<StackDisplayRow>): String {
    val layers = rows.filter { !it.base && it.mergedCount == 0 }
    val merged = layers.count { it.badge == "merged" }
    val active = layers.filter { it.badge != "merged" && it.badge != "closed" }
    val drafts = active.count { it.badge == "draft" }
    fun count(n: Int, word: String) = "$n $word" + if (n == 1) "" else "s"
    val lead = if (details == null || active.isEmpty()) "${count(stack.layers.size, "layer")} on ${stack.base}"
        else "${active.count { it.badge == "ready" || it.badge == "unstable" }} of ${active.size} ready · on ${stack.base}"
    return listOfNotNull(lead, if (details != null && merged > 0) "$merged merged" else null,
        if (drafts > 0) count(drafts, "draft") else null).joinToString(" · ")
}

private val VISIBLE_BADGES = setOf("draft", "merged", "closed", "unstable", "local")

internal class StackLayerRenderer : ListCellRenderer<StackDisplayRow> {
    override fun getListCellRendererComponent(list: JList<out StackDisplayRow>, value: StackDisplayRow, index: Int, selected: Boolean, focus: Boolean): Component {
        val foreground = if (selected) list.selectionForeground else list.foreground
        val muted = if (selected) list.selectionForeground else ProStackedColors.mutedText
        val detail = value.details
        val badge = value.badge
        val smallFont = JBFont.create(list.font, false).asPlain().lessOn(1f)
        val top = JBUI.scale(if (value.base) 5 else 8)
        val nodeX = JBUI.scale(6)
        val nodeY = top + list.getFontMetrics(list.font).height / 2
        return JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            isOpaque = true; background = list.rowBackground(index, selected)
            border = JBUI.Borders.empty(0, 4, 0, 10)
            add(object : JComponent() {
                init {
                    preferredSize = JBUI.size(15, 1)
                    toolTipText = when {
                        value.head -> "Currently checked out"
                        value.base -> "Base branch"
                        value.mergedCount > 0 -> null
                        else -> badge.replaceFirstChar(Char::uppercaseChar)
                    }
                }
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
            fun current() = currentBranchLabel(smallFont, muted)
            val labels = JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(3))).apply {
                isOpaque = false; border = JBUI.Borders.empty(top, 0, if (value.base) 5 else 10, 0)
            }
            add(labels)
            if (value.base) {
                labels.add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(JBLabel(value.branch, AllIcons.Vcs.Branch, SwingConstants.LEADING).apply {
                        this.foreground = muted; putClientProperty("html.disable", true)
                        toolTipText = "Base branch · ${value.branch}"; minimumSize = Dimension(0, preferredSize.height)
                    })
                    if (value.head) add(current(), BorderLayout.EAST)
                })
                preferredSize = Dimension(0, labels.preferredSize.height)
                toolTipText = "Base branch · ${value.branch}"
                return@apply
            }
            val layer = detail?.layer
            val title = layer?.title.orEmpty().ifBlank { value.branch }
            val status = value.status()
            labels.add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(JBLabel(title).apply {
                    this.foreground = foreground; font = JBFont.create(list.font, false).asBold()
                    putClientProperty("html.disable", true); minimumSize = Dimension(0, preferredSize.height)
                    toolTipText = listOfNotNull(layer?.pr?.let { "#$it" }, title).joinToString(" · ")
                })
                add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    if (detail?.resolvedLocally == true) add(JBLabel("Needs push").apply { this.foreground = ProStackedColors.attentionForeground; font = smallFont; toolTipText = "Conflicts are resolved locally. Push the stack to update GitHub." })
                    else if (detail?.hasConflicts == true) add(PullRequestStateBadge().apply { setState("conflicts", list.font); toolTipText = "Merge conflicts with its base" })
                    if (detail?.newerOnGitHub == true) add(JBLabel("Newer on GitHub").apply {
                        this.foreground = ProStackedColors.attentionForeground; font = smallFont
                        toolTipText = "GitHub changed this branch, usually by rebasing it after a layer below merged. Choose Update from GitHub."
                    })
                    if (detail?.repairReason != null || detail?.needsRebase == true) add(JBLabel(if (detail.repairReason != null) "Needs repair" else "Needs rebase").apply {
                        this.foreground = ProStackedColors.attentionForeground; font = smallFont
                        toolTipText = detail.repairReason ?: "Behind its local parent or last-fetched remote base"
                    })
                    if (badge in VISIBLE_BADGES) add(PullRequestStateBadge().apply {
                        setState(badge, list.font)
                        if (badge == "local") toolTipText = "Local branch without a pull request"
                    })
                    // A fixed slot keeps the marks aligned whether or not a layer has one.
                    add(JBLabel(status?.kind).apply { preferredSize = JBUI.size(16, 16); toolTipText = status?.explanation })
                }, BorderLayout.EAST)
            })
            labels.add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                val meta = when {
                    layer?.pr == null -> "Local branch · no pull request".takeIf { title == value.branch } ?: value.branch
                    title == value.branch -> "#${layer.pr}"
                    else -> "#${layer.pr} · ${value.branch}"
                }
                add(JBLabel(meta).apply {
                    this.foreground = muted; font = smallFont; putClientProperty("html.disable", true)
                    minimumSize = Dimension(0, preferredSize.height); toolTipText = "Branch · ${value.branch}"
                })
                if (value.head) add(current(), BorderLayout.EAST)
            })
            labels.add(JPanel().apply {
                isOpaque = false
                layout = BoxLayout(this, BoxLayout.X_AXIS)
                fun stat(text: String, color: Color, tip: String?) = JBLabel(text).apply {
                    this.foreground = color; font = smallFont; maximumSize = preferredSize; toolTipText = tip
                }
                val counts = detail?.counts
                add(stat(counts?.text(compact = true) ?: "Counts unavailable", muted, counts?.text(compact = false)).apply {
                    minimumSize = Dimension(0, preferredSize.height)
                })
                if (detail?.additions != null || detail?.deletions != null) add(stat(" · ", muted, null))
                detail?.additions?.let { add(stat("+$it", ProStackedColors.successForeground, if (it == 1) "1 line added" else "$it lines added")) }
                if (detail?.additions != null && detail.deletions != null) add(Box.createHorizontalStrut(JBUI.scale(4)))
                detail?.deletions?.let { add(stat("−$it", ProStackedColors.failureForeground, if (it == 1) "1 line deleted" else "$it lines deleted")) }
            })
            preferredSize = Dimension(0, labels.preferredSize.height)
            toolTipText = value.downstackBlocker ?: listOfNotNull(value.branch, status?.explanation, detail?.repairReason).joinToString(" · ")
        }
    }
}
