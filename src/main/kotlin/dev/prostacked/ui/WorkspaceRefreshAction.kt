package dev.prostacked.ui

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.icons.AllIcons
import com.intellij.ui.dsl.listCellRenderer.LcrInitParams
import com.intellij.ui.dsl.listCellRenderer.listCellRenderer
import com.intellij.openapi.ui.popup.PopupStep
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project

internal enum class RefreshInterval(val seconds: Int, val label: String) {
    HALF_MINUTE(30, "30 seconds"),
    MINUTE(60, "1 minute"),
    TWO_MINUTES(120, "2 minutes"),
    FIVE_MINUTES(300, "5 minutes"),
    TEN_MINUTES(600, "10 minutes"),
    OFF(0, "Off");

    val tooltip get() = if (this == OFF) "Refresh now · Auto-refresh off" else "Refresh now · Auto-refresh every $label"
}

/** One EDT-owned setting shared by the inbox and all current and future detail tabs. */
internal class RefreshSchedule(savedSeconds: Int = 60, private val save: (Int) -> Unit = {}) {
    private val listeners = mutableSetOf<() -> Unit>()
    var interval = RefreshInterval.entries.firstOrNull { it.seconds == savedSeconds } ?: RefreshInterval.MINUTE
        set(value) {
            if (field == value) return
            save(value.seconds)
            field = value
            listeners.toList().forEach { it() }
        }

    fun listen(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }
}

/** Each opening reads the current project choice, including the keyboard selection. */
internal class RefreshIntervalStep(private val schedule: RefreshSchedule) :
    BaseListPopupStep<RefreshInterval>("Auto-refresh interval", RefreshInterval.entries) {
    init { defaultOptionIndex = values.indexOf(schedule.interval) }

    override fun getTextFor(value: RefreshInterval) =
        if (value == RefreshInterval.MINUTE) "${value.label} (default)" else value.label

    fun checkmark(value: RefreshInterval) =
        if (schedule.interval == value) AllIcons.Actions.Checked else null

    fun renderer() = listCellRenderer<RefreshInterval> {
        if (value == RefreshInterval.OFF) separator {}
        text(getTextFor(value))
        checkmark(value)?.let { mark -> icon(mark) { align = LcrInitParams.Align.RIGHT } }
    }

    override fun onChosen(selectedValue: RefreshInterval, finalChoice: Boolean): PopupStep<*>? {
        schedule.interval = selectedValue
        return PopupStep.FINAL_CHOICE
    }
}

internal fun workspaceRefreshAction(project: Project, manual: AnAction, schedule: RefreshSchedule): AnAction =
    object : SplitButtonAction(DefaultActionGroup(manual)), DumbAware {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun getMainAction(e: AnActionEvent) = manual
        override fun useDynamicSplitButton() = false

        override fun showPopup(e: AnActionEvent): Boolean {
            val step = RefreshIntervalStep(schedule)
            val popup = JBPopupFactory.getInstance().createListPopup(project, step) { step.renderer() }
            val anchor = e.presentation.getClientProperty(CustomComponentAction.COMPONENT_KEY) ?: e.inputEvent?.component
            if (anchor != null && anchor.isShowing) popup.showUnderneathOf(anchor)
            else popup.showInBestPositionFor(e.dataContext)
            return true
        }
    }
