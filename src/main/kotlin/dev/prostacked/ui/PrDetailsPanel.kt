package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.FileColorManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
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
    private val aiAnimation = AiReviewAnimation { repaint() }
    private val analyzeAnimation = AiReviewAnimation(ProStackedIcons.AnalyzeAi) { repaint() }
    private var toolbar: ActionToolbar? = null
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
    private val publishReview = JButton("Submit review").apply {
        addActionListener { actions.publish(includeUnpublished = true, anchor = this) }
        cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
        putClientProperty(com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.DEFAULT_STYLE_KEY, true)
        isOpaque = false
        toolTipText = "Choose comments, add a summary, and submit your review to GitHub"
    }
    private val tree = changedFilesTree(service.project, { service.state.repository?.root }) { path ->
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
        fun action(text: String, description: String, icon: Icon, available: (WorkspaceState) -> Boolean = { true },
                   disabledReason: (WorkspaceState) -> String? = { null }, run: () -> Unit) {
            group.add(object : DumbAwareAction(text, description, icon), TooltipDescriptionProvider {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    val state = service.state
                    val reason = disabledReason(state)
                    e.presentation.isEnabled = state.snapshot != null && available(state) && reason == null
                    if (icon === aiAnimation.icon || icon === analyzeAnimation.icon) {
                        val running = if (icon === aiAnimation.icon) state.aiReviewRunning else state.analyzingThread != null
                        e.presentation.disabledIcon = if (running) icon else null
                        e.presentation.text = if (running) { if (icon === aiAnimation.icon) "Reviewing with AI…" else "Analyzing feedback…" } else text
                    }
                    e.presentation.description = (if (icon === aiAnimation.icon && state.aiReviewRunning)
                        "AI is reviewing this pull request. Comments will appear as private drafts. Use Cancel to stop the review." else description) + (reason?.let { "<br><br>Unavailable: $it" } ?: "")
                }
                override fun actionPerformed(e: AnActionEvent) {
                    val state = service.state
                    if (state.snapshot != null && available(state) && disabledReason(state) == null) run()
                }
            })
        }
        action("Back to Pull Requests", "Return to the PR list, keeping your search, filters, and current checkout.", AllIcons.Actions.Back) { service.backToPullRequests() }
        group.addSeparator()
        action("Review with AI", "Ask AI to review the PR changes and save suggested comments locally. Inspect them in Review unpublished comments before publishing.",
            aiAnimation.icon, { !it.busy && !it.offline }) { service.reviewWithAi() }
        action("Analyze feedback", "Use AI to analyze all published review conversations against the PR and relevant codebase, explain whether feedback applies, and save editable reply drafts. Local drafts are not analyzed; nothing is published or fixed automatically.",
            analyzeAnimation.icon, { !it.busy && !it.offline && it.snapshot?.threads?.any { thread -> thread.comments.isNotEmpty() } == true }) {
            service.state.snapshot?.let { service.analyze(it.threads) }
        }
        action("Request review", "Choose GitHub users or teams and send them a request to review this pull request.",
            AllIcons.General.User, { !it.busy && !it.offline && it.snapshot?.pr?.state == "open" && !it.snapshot.pr.draft }) { actions.requestReview() }
        action("Merge pull request", "Choose a merge method and confirm merging or queueing the PR. For a stack PR, preview the layers to merge. GitHub merge requirements are checked again before proceeding.",
            AllIcons.Vcs.Merge, disabledReason = { it.mergeActionBlockedReason() }) { actions.merge() }
        group.addSeparator()
        action("Review unpublished comments", "Inspect, edit, or discard saved comments and AI suggestions. Mark comments ready to include them in the next publication; they stay local until you publish.",
            ProStackedIcons.ReviewComments) { DraftsDialog(service).show() }
        group.add(actions.moreActions())
        val reviewToolbar = ActionManager.getInstance().createActionToolbar("ProStacked.PrDetails", group, true).apply { targetComponent = this@PrDetailsPanel; setLayoutPolicy(ActionToolbar.AUTO_LAYOUT_POLICY) }
        toolbar = reviewToolbar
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
        val toolbarRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            border = JBUI.Borders.empty(0, 0, 0, 8)
            add(reviewToolbar.component)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply { add(publishReview) }, BorderLayout.EAST)
        }
        add(JPanel(BorderLayout()).apply { add(toolbarRow, BorderLayout.NORTH); add(heading) }, BorderLayout.NORTH)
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
        val animationChanged = aiAnimation.isRunning != state.aiReviewRunning || analyzeAnimation.isRunning != (state.analyzingThread != null)
        aiAnimation.update(state.aiReviewRunning)
        analyzeAnimation.update(state.analyzingThread != null)
        if (animationChanged) toolbar?.updateActionsImmediately()
        val s = state.snapshot ?: return
        val allDrafts = service.drafts()
        val indicators = fileCommentIndicators(s, allDrafts)
        (tree.cellRenderer as ChangedFilesRenderer).let { renderer ->
            if (renderer.comments != indicators) { renderer.comments = indicators; tree.repaint() }
        }
        title.text = s.pr.title; title.toolTipText = title.text
        numberLink.text = "#${s.pr.number}"; numberLink.isEnabled = s.pr.url.isNotBlank()
        numberLink.accessibleContext.accessibleName = "Pull request #${s.pr.number}, view in browser"
        stateLabel.setPullRequest(s.pr)
        branches.text = "${s.pr.head} → ${s.pr.base}"; branches.toolTipText = branches.text
        count.text = "${s.files.size} changed ${if (s.files.size == 1) "file" else "files"}"
        // Viewed flags do not affect the tree presentation; preserve expansion when they change.
        val treeFiles = s.files.map { it.copy(viewed = null) }
        if (renderedPr != s.pr.number || renderedFiles != treeFiles) {
            updatingTree = true
            tree.model = DefaultTreeModel(changedFilesRoot(treeFiles))
            var row = 0; while (row < tree.rowCount) { tree.expandRow(row); row++ }
            renderedFiles = treeFiles; renderedPr = s.pr.number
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
        val publishing = state.busy && state.message == "Publishing review"
        publishReview.text = if (publishing) "Publishing…" else "Submit review"
        publishReview.icon = if (publishing) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        publishReview.disabledIcon = publishReview.icon
        publishReview.isEnabled = !state.busy && !state.offline
        val pendingComments = pendingReviewComments(s, allDrafts)
        draftCount.text = pendingComments.text
        draftCount.isVisible = pendingComments.total > 0
        draftCount.toolTipText = pendingComments.description
        draftCount.accessibleContext.accessibleName = pendingComments.description
    }
    override fun dispose() { aiAnimation.dispose(); analyzeAnimation.dispose(); unsubscribe() }
}
