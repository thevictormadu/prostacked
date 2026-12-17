package dev.prostacked.ui

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager

internal const val TOOL_WINDOW_ID = "ProStacked"

/** Base for actions registered in plugin.xml, so they work from menus, Find Action, and custom shortcuts. */
abstract class ProStackedAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    internal fun home(e: AnActionEvent): WorkspaceService? = e.project?.takeUnless { it.isDisposed }?.let(WorkspaceService::get)
    internal fun active(e: AnActionEvent): WorkspaceService? = home(e)?.let { it.tabs?.active() ?: it }

    /** Runs once the tool window content exists, creating it if the user has not opened ProStacked yet. */
    internal fun withToolWindow(project: Project, action: () -> Unit) {
        val window = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID) ?: return
        window.activate(action)
    }
}

class RefreshWorkspaceAction : ProStackedAction() {
    override fun update(e: AnActionEvent) {
        val host = e.project?.getService(WorkspaceHost::class.java)
        val active = active(e)
        e.presentation.isEnabled = active?.state?.busy != true && host?.home?.state?.busy != true
        val schedule = host?.schedule
        if (schedule != null && e.isFromActionToolbar) {
            e.presentation.text = schedule.interval.tooltip
        }
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val browser = project.getService(WorkspaceHost::class.java).browser
        if (browser == null) withToolWindow(project) {} else browser.refreshNow()
    }
}

class NewPullRequestAction : ProStackedAction() {
    override fun update(e: AnActionEvent) {
        val home = home(e)
        val state = home?.state
        val ready = e.project?.getService(WorkspaceHost::class.java)?.browser == null || state?.repository != null
        e.presentation.isEnabled = state == null || (ready && !state.offline && !state.busy)
    }
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withToolWindow(project) { WorkspaceService.get(project).reviewActions.createPr() }
    }
}

class NewStackAction : ProStackedAction() {
    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        withToolWindow(project) { WorkspaceService.get(project).reviewActions.createStack() }
    }
}

class ShowDraftsAction : ProStackedAction() {
    override fun update(e: AnActionEvent) { e.presentation.isEnabled = active(e)?.state?.snapshot != null }
    override fun actionPerformed(e: AnActionEvent) { active(e)?.showDrafts() }
}

class SubmitReviewAction : ProStackedAction() {
    override fun update(e: AnActionEvent) {
        val state = active(e)?.state
        e.presentation.isEnabled = state?.snapshot != null && !state.busy && !state.offline
    }
    override fun actionPerformed(e: AnActionEvent) { active(e)?.reviewActions?.publish() }
}

class CancelOperationAction : ProStackedAction() {
    override fun update(e: AnActionEvent) {
        val home = home(e)
        e.presentation.isEnabled = home != null && (home.state.busy || home.tabs?.active()?.state?.busy == true)
    }
    override fun actionPerformed(e: AnActionEvent) {
        val home = home(e) ?: return
        listOfNotNull(home, home.tabs?.active()).distinct().filter { it.state.busy }.forEach { it.cancel() }
    }
}

class OpenSettingsAction : ProStackedAction() {
    override fun actionPerformed(e: AnActionEvent) {
        ShowSettingsUtil.getInstance().showSettingsDialog(e.project, dev.prostacked.settings.ProStackedConfigurable::class.java)
    }
}
