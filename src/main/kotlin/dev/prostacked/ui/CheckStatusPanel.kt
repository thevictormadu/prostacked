package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.CheckResult
import java.awt.FlowLayout
import javax.swing.JPanel

internal enum class CheckState { FAILED, PENDING, PASSED, NEUTRAL }

internal fun CheckResult.displayState(): CheckState = when {
    conclusion.lowercase() in setOf("failure", "timed_out", "error", "cancelled", "action_required", "startup_failure", "stale") ||
        status.lowercase() in setOf("failure", "error") -> CheckState.FAILED
    conclusion.lowercase() == "success" || status.lowercase() == "success" -> CheckState.PASSED
    status.lowercase() != "completed" -> CheckState.PENDING
    else -> CheckState.NEUTRAL
}

internal fun checkStatusText(checks: List<CheckResult>): String {
    val failed = checks.count { it.displayState() == CheckState.FAILED }
    val pending = checks.count { it.displayState() == CheckState.PENDING }
    return when {
        failed > 0 -> "$failed failing ${if (failed == 1) "check" else "checks"}"
        pending > 0 -> "$pending ${if (pending == 1) "check" else "checks"} pending"
        checks.isEmpty() -> "No checks reported"
        checks.all { it.displayState() == CheckState.PASSED } -> "All reported checks passed"
        else -> "Checks completed"
    }
}

internal fun checkDetailsOrder(checks: List<CheckResult>) = checks.sortedBy { it.displayState().ordinal }

internal fun checkIcon(state: CheckState) = when (state) {
    CheckState.FAILED -> AllIcons.General.BalloonError
    CheckState.PENDING -> AnimatedIcon.Default.INSTANCE
    CheckState.PASSED -> AllIcons.General.InspectionsOK
    CheckState.NEUTRAL -> AllIcons.General.BalloonInformation
}

/** Compact check summary linking directly to the review's Checks page. */
internal class CheckStatusPanel(private val openChecks: () -> Unit) : JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)) {
    private val summary = JBLabel()
    private val details = ActionLink("Details…").apply {
        toolTipText = "Open Checks"
        addActionListener { openChecks() }
    }
    init { isOpaque = false; add(summary); add(details) }

    fun update(results: List<CheckResult>, optionalIssues: Boolean = false) {
        summary.toolTipText = if (optionalIssues) "Only optional checks are failing or pending" else null
        summary.text = checkStatusText(results)
        summary.icon = checkIcon(results.minByOrNull { it.displayState().ordinal }?.displayState() ?: CheckState.NEUTRAL)
        details.isVisible = results.isNotEmpty()
    }
}
