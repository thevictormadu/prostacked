package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.CheckResult
import java.awt.*
import java.net.URI
import javax.swing.*

internal fun checkStatusLabel(check: CheckResult): String = when (check.conclusion.lowercase()) {
    "timed_out" -> "Timed out"
    "cancelled" -> "Cancelled"
    "action_required" -> "Action required"
    "skipped" -> "Skipped"
    "neutral" -> "Neutral"
    "stale" -> "Stale"
    else -> when (check.displayState()) {
        CheckState.FAILED -> "Failed"
        CheckState.PASSED -> "Passed"
        CheckState.PENDING -> if (check.status.lowercase() == "in_progress") "Running" else "Pending"
        CheckState.NEUTRAL -> "Completed"
    }
}

private fun checkColor(state: CheckState): Color = when (state) {
    CheckState.FAILED -> ProStackedColors.checkFailed
    CheckState.PENDING -> ProStackedColors.checkPending
    CheckState.PASSED -> ProStackedColors.checkPassed
    CheckState.NEUTRAL -> UIUtil.getContextHelpForeground()
}

/** Include run/job IDs so identically named checks can still be distinguished. */
internal fun checkSource(check: CheckResult): String {
    val uri = runCatching { URI(check.url) }.getOrNull() ?: return ""
    val run = Regex("/actions/runs/(\\d+)(?:/job/(\\d+))?").find(uri.path.orEmpty())
    return if (run != null) "Run #${run.groupValues[1]}" + run.groupValues[2].takeIf(String::isNotBlank)?.let { " · Job #$it" }.orEmpty()
    else uri.host.orEmpty()
}

internal fun checkHasJobLog(check: CheckResult): Boolean =
    Regex("https://github\\.com/[^/]+/[^/]+/actions/runs/\\d+/job/\\d+.*").matches(check.url)

internal fun checksPage(number: Int, checks: List<CheckResult>, openBrowser: (CheckResult) -> Unit,
                        viewLog: (CheckResult) -> Unit, demo: Boolean = false, hasConflicts: Boolean = false): JComponent {
    val page = ReviewPage()
    if (hasConflicts) page.add(ActionBanner(warning = true).apply {
        add(JBLabel("Merge conflicts prevent merging", com.intellij.icons.AllIcons.General.Warning, SwingConstants.LEADING))
    })
    val overall = checks.minByOrNull { it.displayState().ordinal }?.displayState() ?: CheckState.NEUTRAL
    page.add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
        isOpaque = false; border = JBUI.Borders.emptyBottom(8)
        accessibleContext.accessibleName = "Checks for pull request #$number"
        add(JBLabel(checkStatusText(checks), checkIcon(overall), SwingConstants.LEADING).apply {
            iconTextGap = JBUI.scale(8); foreground = checkColor(overall); font = JBFont.label().asBold()
        }, BorderLayout.NORTH)
        val counts = CheckState.entries.mapNotNull { state ->
            checks.count { it.displayState() == state }.takeIf { it > 0 }?.let { count ->
                "$count ${when (state) { CheckState.FAILED -> "failed"; CheckState.PENDING -> "pending"; CheckState.PASSED -> "passed"; CheckState.NEUTRAL -> "neutral / skipped" }}"
            }
        }.joinToString("  ·  ")
        add(mutedCheckText(if (checks.isEmpty()) "Checks will appear here when GitHub reports results for this commit." else counts))
    })
    checkDetailsOrder(checks).forEach { page.add(checkRow(it, openBrowser, viewLog, demo)) }
    return JBScrollPane(page).apply {
        border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }
}

/** One compact row per check: status icon, name, status and source, actions on the right; long output is collapsed. */
private fun checkRow(check: CheckResult, openBrowser: (CheckResult) -> Unit, viewLog: (CheckResult) -> Unit, demo: Boolean) =
    JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
        isOpaque = false
        border = BorderFactory.createCompoundBorder(JBUI.Borders.customLineTop(JBColor.border()), JBUI.Borders.empty(8, 0))
        val state = check.displayState()
        add(JBLabel(checkIcon(state)).apply {
            verticalAlignment = SwingConstants.TOP; toolTipText = checkStatusLabel(check)
        }, BorderLayout.WEST)
        val details = check.summary.takeIf(String::isNotBlank)?.let { summary ->
            markdownView(summary).apply { border = JBUI.Borders.emptyTop(4); isVisible = false }
        }
        val actions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(12), 0)).apply {
            isOpaque = false
            val hasLog = demo || checkHasJobLog(check)
            add(ActionLink("View log").apply {
                isEnabled = hasLog; isVisible = hasLog
                toolTipText = "Read the log for ${check.name}"
                addActionListener { viewLog(check) }
            })
            add(ActionLink("Open in browser").apply {
                isEnabled = check.url.startsWith("https://") || check.url.startsWith("http://")
                isVisible = isEnabled
                toolTipText = check.url
                addActionListener { openBrowser(check) }
            })
        }
        add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(2))).apply {
            isOpaque = false
            add(JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                isOpaque = false
                add(JBLabel(check.name).apply {
                    putClientProperty("html.disable", true)
                    toolTipText = check.name; minimumSize = Dimension(0, preferredSize.height)
                })
                add(actions, BorderLayout.EAST)
            })
            val meta = mutedCheckText(listOf(checkStatusLabel(check), checkSource(check)).filter(String::isNotBlank).joinToString(" · ")).apply {
                toolTipText = text; minimumSize = Dimension(0, preferredSize.height)
            }
            add(details?.let { view ->
                JPanel().apply {
                    isOpaque = false
                    layout = javax.swing.BoxLayout(this, javax.swing.BoxLayout.X_AXIS)
                    add(meta)
                    add(ActionLink("Show details").apply {
                        font = JBFont.medium(); border = JBUI.Borders.emptyLeft(12)
                        addActionListener {
                            view.isVisible = !view.isVisible
                            text = if (view.isVisible) "Hide details" else "Show details"
                            view.parent.revalidate(); view.parent.repaint()
                        }
                    })
                    add(javax.swing.Box.createHorizontalGlue())
                }
            } ?: meta)
            details?.let(::add)
        })
    }

private fun mutedCheckText(value: String) = JBLabel(value).apply {
    putClientProperty("html.disable", true); foreground = UIUtil.getContextHelpForeground()
    font = JBFont.medium()
}
