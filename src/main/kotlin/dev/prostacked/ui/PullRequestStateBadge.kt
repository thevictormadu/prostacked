package dev.prostacked.ui

import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import dev.prostacked.core.mergeBlockedReason
import java.awt.*
import javax.swing.JLabel

internal const val UNSTABLE_HINT = "Mergeable with failing optional checks"
internal fun String.hasFailedChecks() = this == "FAILURE" || this == "ERROR"

internal fun PullRequest.displayState() = when {
    state == "open" && draft -> "draft"
    onlyOptionalCheckIssues && checksStatus.hasFailedChecks() && mergeBlockedReason() == null -> "unstable"
    else -> state
}

/** Shared by list rows, the changed-files header, and the summary. */
internal class PullRequestStateBadge : JLabel() {
    private var fill: Color = Color.GRAY
    init { border = JBUI.Borders.empty(1, 5); isOpaque = false }
    fun setPullRequest(pr: PullRequest, baseFont: Font = JBFont.label()) =
        setState(pr.displayState(), baseFont)

    fun setState(state: String, baseFont: Font) {
        text = state.replaceFirstChar(Char::uppercaseChar)
        toolTipText = when (state) {
            "unstable" -> UNSTABLE_HINT
            "draft" -> "Draft pull request: not ready for review"
            "open" -> "Open pull request"
            "merged" -> "Merged"
            "closed" -> "Closed without merging"
            else -> null
        }
        font = JBFont.create(baseFont, false).asPlain().lessOn(3f)
        val colors = when (state) {
            "ready", "open" -> ProStackedColors.successBackground to ProStackedColors.successForeground
            "unstable" -> ProStackedColors.unstableBackground to ProStackedColors.unstableForeground
            "blocked downstack" -> ProStackedColors.blockedBackground to ProStackedColors.blockedForeground
            "not ready", "warning" -> ProStackedColors.notReadyBackground to ProStackedColors.notReadyForeground
            "merged" -> ProStackedColors.mergedBackground to ProStackedColors.mergedForeground
            "closed", "conflicts" -> ProStackedColors.failureBackground to ProStackedColors.failureForeground
            else -> ProStackedColors.neutralBackground to ProStackedColors.neutralForeground
        }
        fill = colors.first; foreground = colors.second
    }
    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.color = fill
        graphics.fillRoundRect(0, 0, width, height, JBUI.scale(5), JBUI.scale(5))
        graphics.dispose()
        super.paintComponent(g)
    }
}
