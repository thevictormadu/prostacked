package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.FileColorManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Font
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath

internal class PrDetailsPanel(private val service: WorkspaceService) : JPanel(BorderLayout()), Disposable {
    private val actions = WorkspaceActions(service)
    private val title = JBLabel().apply { putClientProperty("html.disable", true); font = font.deriveFont(Font.BOLD, 16f) }
    private val numberLink = ActionLink("").apply {
        toolTipText = "View in browser"
        addActionListener { service.state.snapshot?.pr?.url?.takeIf(String::isNotBlank)?.let(BrowserUtil::browse) }
    }
    private val stateLabel = PullRequestStateBadge()
    private val branches = JBLabel().apply { putClientProperty("html.disable", true) }
    private val count = JBLabel()
    private val checks = JBLabel()
    private val draftCount = JBLabel()
    private val tree = changedFilesTree { path ->
        val colors = FileColorManager.getInstance(service.project)
        if (!colors.isEnabled || !colors.isEnabledForProjectView) null else {
            val root = service.state.repository?.root
            val file = root?.resolve(path)?.let { LocalFileSystem.getInstance().findFileByNioFile(it) }
            file?.let(colors::getFileColor)
        }
    }
    private var renderedFiles: List<ChangedFile>? = null
    private var renderedPr: Int? = null
    private var updatingTree = false
    private val unsubscribe: () -> Unit
    init {
        val group = DefaultActionGroup()
        fun action(text: String, icon: Icon, available: (WorkspaceState) -> Boolean = { true }, run: () -> Unit) {
            group.add(object : DumbAwareAction(text, text, icon) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    val state = service.state
                    e.presentation.isEnabled = state.snapshot != null && available(state)
                }
                override fun actionPerformed(e: AnActionEvent) = run()
            })
        }
        action("Back to Pull Requests", AllIcons.Actions.Back) { service.backToPullRequests() }
        group.addSeparator()
        action("Review with Copilot", AllIcons.Actions.AiIntentionBulb, { !it.busy && !it.offline }) { service.reviewWithCopilot() }
        action("Analyze feedback", AllIcons.Actions.Find, { !it.busy && !it.offline }) { service.state.snapshot?.let { service.analyze(it.threads.filterNot(ReviewThread::resolved)) } }
        action("Request review", AllIcons.General.User, { !it.busy && !it.offline && it.snapshot?.pr?.state == "open" }) { actions.requestReview() }
        action("Merge pull request", AllIcons.Vcs.Merge, { !it.busy && !it.offline && it.snapshot?.pr?.state == "open" && it.snapshot.pr.draft.not() }) { actions.merge() }
        group.addSeparator()
        action("Review private drafts", AllIcons.Actions.Edit) { DraftsDialog(service).show() }
        action("Publish ready comments", AllIcons.Actions.Upload, { !it.busy && !it.offline }) { actions.publish() }
        action("More pull request actions", AllIcons.Actions.MoreHorizontal, { !it.busy }) { actions.more() }
        val toolbar = ActionManager.getInstance().createActionToolbar("ProStacked.PrDetails", group, true).apply { targetComponent = this@PrDetailsPanel }
        val heading = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8, 12)
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                add(JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
                    add(title)
                    add(numberLink, BorderLayout.EAST)
                })
                add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, JBUI.scale(3))).apply { add(stateLabel) }, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(column(branches, ActionLink("View Summary & Activity").apply { addActionListener { service.openSummary() } }, count))
        }
        add(JPanel(BorderLayout()).apply { add(toolbar.component, BorderLayout.NORTH); add(heading) }, BorderLayout.NORTH)
        add(JBScrollPane(tree).apply { border = JBUI.Borders.empty() })
        add(column(checks, draftCount).apply { border = JBUI.Borders.empty(10, 12) }, BorderLayout.SOUTH)
        tree.addTreeSelectionListener { if (!updatingTree) selectedFile()?.let { service.openDiff(it) } }
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || tree.getPathForLocation(e.x, e.y) == null) return
                selectedFile()?.let { service.openDiff(it, focus = e.clickCount == 2) }
            }
        })
        tree.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openDiff")
        tree.actionMap.put("openDiff", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { selectedFile()?.let { service.openDiff(it, true) } }
        })
        unsubscribe = service.listen(::render)
    }
    private fun selectedFile() = ((tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? FileTreeEntry)?.file
    private fun render(state: WorkspaceState) {
        val s = state.snapshot ?: return
        title.text = s.pr.title; title.toolTipText = title.text
        numberLink.text = "#${s.pr.number}"; numberLink.isEnabled = s.pr.url.isNotBlank()
        numberLink.accessibleContext.accessibleName = "Pull request #${s.pr.number}, view in browser"
        stateLabel.setPullRequest(s.pr)
        branches.text = "${s.pr.head} → ${s.pr.base}"; branches.toolTipText = branches.text
        count.text = "${s.files.size} changed ${if (s.files.size == 1) "file" else "files"}"
        if (renderedPr != s.pr.number || renderedFiles != s.files) {
            updatingTree = true
            tree.model = DefaultTreeModel(changedFilesRoot(s.files))
            var row = 0; while (row < tree.rowCount) { tree.expandRow(row); row++ }
            renderedFiles = s.files; renderedPr = s.pr.number
            updatingTree = false
        }
        if (selectedFile()?.path != state.selectedDiffPath) {
            updatingTree = true
            val root = tree.model.root as DefaultMutableTreeNode
            val node = root.depthFirstEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>()
                .firstOrNull { (it.userObject as? FileTreeEntry)?.file?.path == state.selectedDiffPath && state.selectedDiffPath != null }
            tree.selectionPath = node?.let { TreePath(it.path) }
            updatingTree = false
        }
        val failed = s.checks.count { it.conclusion in setOf("failure", "timed_out", "error", "cancelled", "action_required") }
        val pending = s.checks.count { it.status !in setOf("completed", "success", "failure", "error") }
        checks.text = when { failed > 0 -> "$failed failing ${if (failed == 1) "check" else "checks"}"; pending > 0 -> "$pending checks pending"; s.checks.isEmpty() -> "No checks reported"; else -> "All reported checks passed" }
        checks.icon = if (failed > 0) AllIcons.General.Warning else if (pending > 0 || s.checks.isEmpty()) AllIcons.General.BalloonInformation else AllIcons.General.InspectionsOK
        val drafts = service.drafts().filter { it.state != DraftState.PUBLISHED }
        draftCount.text = "${drafts.size} private drafts · ${drafts.count { it.state == DraftState.READY }} ready"
    }
    override fun dispose() { unsubscribe() }
}
