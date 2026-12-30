package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.ClickListener
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import java.awt.Cursor
import java.awt.event.MouseEvent

private const val WIDGET_ID = "ProStacked.CurrentPullRequest"

/** The open pull request whose head is the checked-out branch of this repository, not a fork's same-named branch. */
internal fun currentBranchPull(state: WorkspaceState): PullRequest? {
    return state.pulls.firstOrNull { it.isCheckedOut(state) }
}

internal fun PullRequest.isCheckedOut(workspace: WorkspaceState): Boolean {
    val repo = workspace.repository ?: return false
    return state == "open" && head == workspace.branch && (headRepository.isBlank() || headRepository.equals(repo.slug, true))
}

/** Marks the checked-out branch the same way in the inbox and the stack view. */
internal fun currentBranchLabel(font: java.awt.Font, color: java.awt.Color) = JBLabel("Current", com.intellij.icons.AllIcons.Vcs.Branch, javax.swing.SwingConstants.LEADING).apply {
    foreground = color; this.font = font; iconTextGap = com.intellij.util.ui.JBUI.scale(2)
    toolTipText = "Currently checked out"
}

internal fun currentPullTooltip(pr: PullRequest): String {
    val status = pr.indicator()?.explanation ?: if (pr.draft) "Draft" else "Open"
    return "<html><b>#${pr.number}</b> ${StringUtil.escapeXmlEntities(pr.title)}<br>${StringUtil.escapeXmlEntities(status)}<br>Click to open the review</html>"
}

class CurrentPullRequestWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = WIDGET_ID
    override fun getDisplayName() = "ProStacked Pull Request"
    override fun createWidget(project: Project): StatusBarWidget = CurrentPullRequestWidget(project)
}

private class CurrentPullRequestWidget(private val project: Project) : CustomStatusBarWidget {
    private var pull: PullRequest? = null
    private val label = JBLabel().apply {
        border = JBUI.Borders.empty(0, 6)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        isVisible = false
    }
    private val unsubscribe: () -> Unit = WorkspaceService.get(project).listen(::render)

    init {
        object : ClickListener() {
            override fun onClick(event: MouseEvent, clickCount: Int): Boolean {
                val pr = pull ?: return false
                ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)?.show()
                WorkspaceService.get(project).openReview(pr)
                return true
            }
        }.installOn(label)
    }

    private fun render(state: WorkspaceState) {
        val pr = currentBranchPull(state)
        pull = pr
        label.isVisible = pr != null
        if (pr == null) return
        label.text = "PR #${pr.number}"
        label.icon = pr.indicator()?.kind ?: com.intellij.icons.AllIcons.Vcs.Vendors.Github
        label.toolTipText = currentPullTooltip(pr)
    }

    override fun ID() = WIDGET_ID
    override fun getComponent() = label
    override fun install(statusBar: StatusBar) {}
    override fun dispose() = unsubscribe()
}
