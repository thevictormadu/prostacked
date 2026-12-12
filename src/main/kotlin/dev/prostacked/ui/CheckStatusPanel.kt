package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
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
    CheckState.PENDING -> AllIcons.Process.Step_1
    CheckState.PASSED -> AllIcons.General.InspectionsOK
    CheckState.NEUTRAL -> AllIcons.General.BalloonInformation
}

/** Compact check summary with a native, searchable list of browser destinations. */
internal class CheckStatusPanel : JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)) {
    private val summary = JBLabel()
    private var checks = emptyList<CheckResult>()
    private val details = ActionLink("Details…").apply { addActionListener { showDetails() } }
    init { isOpaque = false; add(summary); add(details) }

    fun update(results: List<CheckResult>) {
        checks = results
        summary.text = checkStatusText(results)
        summary.icon = checkIcon(results.minByOrNull { it.displayState().ordinal }?.displayState() ?: CheckState.NEUTRAL)
        details.isVisible = results.isNotEmpty()
        details.toolTipText = "Open check details in your browser"
    }

    private fun showDetails() {
        val group = DefaultActionGroup()
        checkDetailsOrder(checks).forEach { check ->
            group.add(object : DumbAwareAction(check.name, check.toString(), checkIcon(check.displayState())) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    e.presentation.isEnabled = check.url.startsWith("https://") || check.url.startsWith("http://")
                    e.presentation.description = if (e.presentation.isEnabled) check.toString() else "${check.name}: no details URL provided"
                }
                override fun actionPerformed(e: AnActionEvent) { BrowserUtil.browse(check.url) }
            })
        }
        JBPopupFactory.getInstance().createActionGroupPopup("Open in Browser", group,
            DataManager.getInstance().getDataContext(details), JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true)
            .showUnderneathOf(details)
    }
}
