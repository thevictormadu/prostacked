package dev.prostacked.ui

import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAware

internal enum class RefreshInterval(val seconds: Int, val label: String) {
    HALF_MINUTE(30, "30 seconds"),
    MINUTE(60, "1 minute"),
    TWO_MINUTES(120, "2 minutes"),
    FIVE_MINUTES(300, "5 minutes"),
    TEN_MINUTES(600, "10 minutes"),
    OFF(0, "Off");

    val tooltip: String get() = if (this == OFF) dev.prostacked.ProStackedBundle.message("refresh.tooltip.off")
        else dev.prostacked.ProStackedBundle.message("refresh.tooltip.every", label)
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

/** A native, checkable interval choice in the refresh split button's dropdown. */
internal class RefreshIntervalAction(val interval: RefreshInterval, private val schedule: RefreshSchedule) :
    ToggleAction(if (interval == RefreshInterval.MINUTE) "${interval.label} (default)" else interval.label), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    fun selected() = schedule.interval == interval
    fun choose() { schedule.interval = interval }
    override fun isSelected(e: AnActionEvent) = selected()
    override fun setSelected(e: AnActionEvent, state: Boolean) { if (state) choose() }
}

internal fun refreshIntervalActions(schedule: RefreshSchedule) =
    RefreshInterval.entries.map { RefreshIntervalAction(it, schedule) }

internal fun workspaceRefreshAction(manual: AnAction, schedule: RefreshSchedule): AnAction {
    val group = DefaultActionGroup().apply {
        add(manual)
        addSeparator(dev.prostacked.ProStackedBundle.message("refresh.autoRefresh"))
        refreshIntervalActions(schedule).forEach { if (it.interval == RefreshInterval.OFF) addSeparator(); add(it) }
    }
    return object : SplitButtonAction(group), DumbAware {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun getMainAction(e: AnActionEvent) = manual
        override fun useDynamicSplitButton() = false
    }
}
