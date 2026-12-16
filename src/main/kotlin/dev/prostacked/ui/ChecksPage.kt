package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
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
    CheckState.FAILED -> JBColor(0xB3261E, 0xF28B82)
    CheckState.PENDING -> JBColor(0x876000, 0xE8BD69)
    CheckState.PASSED -> JBColor(0x257339, 0x81C995)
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
    page.add(JPanel(BorderLayout()).apply {
        isOpaque = false; border = JBUI.Borders.emptyBottom(8)
        add(JBLabel("Checks").apply { font = font.deriveFont(Font.BOLD, font.size2D + 8) })
        add(mutedCheckText("Pull request #$number"), BorderLayout.EAST)
    })
    if (hasConflicts) page.add(ActionBanner(warning = true).apply {
        add(JBLabel("Merge conflicts prevent merging", com.intellij.icons.AllIcons.General.Warning, SwingConstants.LEADING))
    })
    val overall = checks.minByOrNull { it.displayState().ordinal }?.displayState() ?: CheckState.NEUTRAL
    page.add(JPanel(BorderLayout(0, JBUI.scale(8))).apply {
        isOpaque = false; border = JBUI.Borders.emptyBottom(12)
        add(JBLabel(checkStatusText(checks), checkIcon(overall), SwingConstants.LEADING).apply {
            iconTextGap = JBUI.scale(8); foreground = checkColor(overall); font = font.deriveFont(Font.BOLD)
        }, BorderLayout.NORTH)
        val counts = CheckState.entries.mapNotNull { state ->
            checks.count { it.displayState() == state }.takeIf { it > 0 }?.let { count ->
                "$count ${when (state) { CheckState.FAILED -> "failed"; CheckState.PENDING -> "pending"; CheckState.PASSED -> "passed"; CheckState.NEUTRAL -> "neutral / skipped" }}"
            }
        }.joinToString("  ·  ")
        add(mutedCheckText(if (checks.isEmpty()) "Checks will appear here when GitHub reports results for this commit." else counts))
    })
    checkDetailsOrder(checks).forEach { check ->
        page.add(CheckCard().apply {
            val state = check.displayState()
            val top = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                isOpaque = false
                add(JBLabel(check.name).apply {
                    putClientProperty("html.disable", true); font = font.deriveFont(Font.BOLD)
                    toolTipText = check.name; minimumSize = Dimension(0, preferredSize.height)
                })
                add(CheckBadge(checkStatusLabel(check), state), BorderLayout.EAST)
            }
            val actions = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(14), 0)).apply {
                isOpaque = false
                add(ActionLink("Open in browser").apply {
                    isEnabled = check.url.startsWith("https://") || check.url.startsWith("http://")
                    toolTipText = if (isEnabled) check.url else "GitHub did not provide a details URL for this check"
                    addActionListener { openBrowser(check) }
                })
                add(ActionLink("View log").apply {
                    isEnabled = demo || checkHasJobLog(check)
                    toolTipText = if (isEnabled) "Read the log for ${check.name}" else "Open this check in your browser to view its output"
                    addActionListener { viewLog(check) }
                })
            }
            val metadata = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                isOpaque = false
                add(mutedCheckText(checkSource(check).ifBlank { "No details URL provided" }).apply { toolTipText = text; minimumSize = Dimension(0, preferredSize.height) })
                add(actions, BorderLayout.EAST)
            }
            add(JPanel(BorderLayout(0, JBUI.scale(10))).apply {
                isOpaque = false; add(top, BorderLayout.NORTH); add(metadata)
            }, BorderLayout.NORTH)
            if (check.summary.isNotBlank()) add(markdownView(check.summary).apply { border = JBUI.Borders.emptyTop(12) })
        })
    }
    return JBScrollPane(page).apply {
        border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }
}

private fun mutedCheckText(value: String) = JBLabel(value).apply {
    putClientProperty("html.disable", true); foreground = UIUtil.getContextHelpForeground()
    font = font.deriveFont(Font.PLAIN, font.size2D - 1)
}

private class CheckCard : JPanel(BorderLayout()) {
    init { isOpaque = false; border = JBUI.Borders.empty(14, 16) }
    override fun paintComponent(g: Graphics) {
        val copy = g.create() as Graphics2D
        try {
            copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            copy.color = JBColor.namedColor("Checks.cardBackground", JBColor(0xF7F8FA, 0x222427))
            copy.fillRoundRect(0, 0, width - 1, height - 1, JBUI.scale(12), JBUI.scale(12))
            copy.color = JBColor.border()
            copy.drawRoundRect(0, 0, width - 1, height - 1, JBUI.scale(12), JBUI.scale(12))
        } finally { copy.dispose() }
        super.paintComponent(g)
    }
}

private class CheckBadge(text: String, state: CheckState) : JBLabel(text, checkIcon(state), SwingConstants.LEADING) {
    init {
        isOpaque = false; foreground = checkColor(state); iconTextGap = JBUI.scale(5)
        font = font.deriveFont(Font.PLAIN, font.size2D - 1); border = JBUI.Borders.empty(3, 8)
    }
    override fun paintComponent(g: Graphics) {
        val copy = g.create() as Graphics2D
        try {
            copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            copy.color = Color(foreground.red, foreground.green, foreground.blue, 26)
            copy.fillRoundRect(0, 0, width, height, JBUI.scale(10), JBUI.scale(10))
        } finally { copy.dispose() }
        super.paintComponent(g)
    }
}
