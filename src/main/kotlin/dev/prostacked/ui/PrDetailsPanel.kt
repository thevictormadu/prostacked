package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ide.DataManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopup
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
import java.awt.FlowLayout
import java.awt.datatransfer.StringSelection
import kotlinx.coroutines.Job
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
    private val heading = PrDetailsHeader(
        { service.state.snapshot?.pr?.url?.takeIf(String::isNotBlank)?.let(BrowserUtil::browse) },
        ::showBaseMenu, service::openSummary)
    private var baseLookup: Job? = null
    private var baseLookupKey: List<Any?>? = null
    private var baseLookupPulls: List<PullRequest>? = null
    private var baseLookupGeneration = 0
    private var basePull: PullRequest? = null
    private var baseLookupMessage = "Looking for a pull request…"
    private var baseMenu: JBPopup? = null
    private var disposed = false
    private var commitLookup: Job? = null
    private var commitKey: List<Any?>? = null
    private var commitChoices: List<CreationCommit> = emptyList()
    private var commitChanges: CreationDiffPreview? = null
    private var commitPopup: JBPopup? = null
    private val commitSelector = ActionLink("Loading commits…").apply {
        autoHideOnDisable = false
        toolTipText = "Show all PR changes or inspect one commit against its first parent"
        addActionListener { showCommitPicker() }
    }
    private val commitCaption = JBLabel().apply { isVisible = false; putClientProperty("html.disable", true) }
    private val commitRow = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(0, 12, 8, 12)
        add(JPanel(BorderLayout()).apply {
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                add(JBLabel("Changes from ").apply { font = font.deriveFont(java.awt.Font.BOLD) }); add(commitSelector)
            })
            add(heading.count, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(commitCaption)
    }
    private val checks = CheckStatusPanel()
    private val draftCount = JBLabel().apply {
        icon = object : Icon {
            override fun getIconWidth() = JBUI.scale(8)
            override fun getIconHeight() = JBUI.scale(8)
            override fun paintIcon(c: java.awt.Component?, g: java.awt.Graphics, x: Int, y: Int) {
                val graphics = g.create() as java.awt.Graphics2D
                graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                graphics.color = com.intellij.ui.JBColor(0xB07800, 0xE8B960)
                graphics.fillOval(x, y, iconWidth, iconHeight); graphics.dispose()
            }
        }
        iconTextGap = JBUI.scale(5)
    }
    private val publishReview = JButton("Submit review").apply {
        addActionListener { actions.publish(includeUnpublished = true, anchor = this) }
        cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
        putClientProperty(com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.DEFAULT_STYLE_KEY, true)
        isOpaque = false
        toolTipText = "Choose comments, add a summary, and submit your review to GitHub"
    }
    private val postPullRequest = button("Post Pull Request", actions::postPullRequest).apply {
        isVisible = false
        toolTipText = "Mark this draft pull request ready for review on GitHub"
    }
    private val operationStatus = JBLabel().apply { isVisible = false; putClientProperty("html.disable", true) }
    private val cancelOperation = ActionLink("Cancel").apply { addActionListener { service.cancel() } }
    private val operationProgress = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
        isOpaque = false; isVisible = false; add(operationStatus); add(cancelOperation, BorderLayout.EAST)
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
                   disabledReason: (WorkspaceState) -> String? = { null }, run: (AnActionEvent) -> Unit) {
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
                    if (state.snapshot != null && available(state) && disabledReason(state) == null) run(e)
                }
            })
        }
        action("Back to Pull Requests", "Return to the PR list, keeping your search, filters, and current checkout.", AllIcons.Actions.Back) { service.backToPullRequests() }
        group.addSeparator()
        group.add(ReviewContextAction(service) { toolbar?.component })
        action("Review with AI", "Ask AI to review the PR changes and save suggested comments locally. Inspect them in the diff before publishing your review.",
            aiAnimation.icon, { !it.busy && !it.offline }) { service.reviewWithAi() }
        action("Analyze feedback", "Use AI to analyze current published review conversations against the PR and relevant codebase, explain whether feedback applies, and save editable reply drafts. Outdated comments and local drafts are skipped; nothing is published or fixed automatically.",
            analyzeAnimation.icon, { !it.busy && !it.offline && it.snapshot?.threads?.any { thread -> thread.eligibleForBulkAnalysis } == true }) {
            service.state.snapshot?.let { service.analyze(it.threads, excludeOutdated = true) }
        }
        action("Request review", "Choose GitHub users or teams and send them a request to review this pull request.",
            AllIcons.General.User, { !it.busy && !it.offline && it.snapshot?.pr?.state == "open" && !it.snapshot.pr.draft }) { event ->
            actions.requestReview(event.inputEvent?.component as? JComponent ?: this@PrDetailsPanel)
        }
        action("Merge pull request", "Choose a merge method and confirm merging or queueing the PR. For a stack PR, preview the layers to merge. GitHub merge requirements are checked again before proceeding.",
            AllIcons.Vcs.Merge, disabledReason = { it.mergeActionBlockedReason() }) { actions.merge() }
        group.add(actions.moreActions { toolbar?.component })
        val reviewToolbar = ActionManager.getInstance().createActionToolbar("ProStacked.PrDetails", group, true).apply {
            targetComponent = this@PrDetailsPanel
            setLayoutPolicy(ActionToolbar.AUTO_LAYOUT_POLICY)
        }
        toolbar = reviewToolbar
        val toolbarRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            border = JBUI.Borders.empty(0, 0, 0, 8)
            add(reviewToolbar.component)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
                add(draftCount); add(publishReview)
            }, BorderLayout.EAST)
        }
        add(JPanel(BorderLayout()).apply { add(toolbarRow, BorderLayout.NORTH); add(heading); add(commitRow, BorderLayout.SOUTH) }, BorderLayout.NORTH)
        add(JBScrollPane(tree).apply { border = JBUI.Borders.empty() })
        add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(10))).apply {
            border = JBUI.Borders.empty(10, 12)
            add(operationProgress); add(checks)
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { add(postPullRequest) })
        }, BorderLayout.SOUTH)
        tree.addTreeSelectionListener { if (!updatingTree) selectedFile()?.let { openSelectedDiff(it) } }
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || tree.getPathForLocation(e.x, e.y) == null) return
                selectedFile()?.let { openSelectedDiff(it, e.clickCount == 2) }
            }
        })
        tree.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openDiff")
        tree.actionMap.put("openDiff", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { selectedFile()?.let { openSelectedDiff(it, true) } }
        })
        unsubscribe = service.listen(::render)
    }
    private fun resolveBasePull(state: WorkspaceState) {
        val pr = state.snapshot?.pr ?: return
        val key = listOf(state.repository, pr.number, pr.base, state.offline, state.pulls)
        if (key == baseLookupKey && state.pulls === baseLookupPulls) return
        baseLookup?.cancel(); baseLookupKey = key; baseLookupPulls = state.pulls
        val generation = ++baseLookupGeneration
        baseMenu?.cancel(); baseMenu = null; basePull = null
        baseLookupMessage = "Looking for a pull request…"
        heading.base.icon = com.intellij.ui.AnimatedIcon.Default.INSTANCE
        baseLookup = service.findBaseBranchPullRequest(pr) { result ->
            if (disposed || generation != baseLookupGeneration) return@findBaseBranchPullRequest
            basePull = result.getOrNull()
            heading.base.icon = null
            baseLookupMessage = when {
                result.isFailure -> "Could not look up this branch. Refresh to retry."
                basePull != null -> "Check out ${pr.base} and review PR #${basePull!!.number}"
                state.offline -> "No cached pull request for this branch. Reconnect to check GitHub."
                else -> "No pull request for this branch"
            }
            baseLookup = null
            if (baseMenu?.isVisible == true && heading.base.isShowing) {
                baseMenu?.cancel(); showBaseMenu()
            }
        }
    }
    private fun showBaseMenu() {
        val pr = service.state.snapshot?.pr ?: return
        val repo = service.state.repository
        val target = basePull
        fun active() = !disposed && service.state.repository == repo && service.state.snapshot?.pr?.number == pr.number
        val group = DefaultActionGroup().apply {
            add(object : DumbAwareAction("Open pull request for this branch", baseLookupMessage, AllIcons.Actions.CheckOut) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    e.presentation.isEnabled = active() && target != null && !service.state.busy
                    e.presentation.description = if (service.state.busy) "Wait for the current operation to finish." else baseLookupMessage
                }
                override fun actionPerformed(e: AnActionEvent) {
                    if (active() && !service.state.busy && target != null) service.openReview(target)
                }
            })
            add(object : DumbAwareAction("Copy branch name", "Copy ${pr.base}", AllIcons.Actions.Copy) {
                override fun actionPerformed(e: AnActionEvent) { CopyPasteManager.getInstance().setContents(StringSelection(pr.base)) }
            })
        }
        baseMenu?.cancel()
        baseMenu = JBPopupFactory.getInstance().createActionGroupPopup(if (target == null) baseLookupMessage else null, group,
            DataManager.getInstance().getDataContext(heading.base), JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true)
            .apply { showUnderneathOf(heading.base) }
    }
    private fun updateCommits(state: WorkspaceState) {
        val pr = state.snapshot?.pr ?: return
        val key = listOf(state.repository, pr.number, pr.headSha)
        if (commitKey != key) {
            commitLookup?.cancel(); commitPopup?.cancel()
            commitKey = key; commitChoices = emptyList(); commitChanges = null
            commitSelector.text = "Loading commits…"; commitSelector.isEnabled = false
            commitLookup = service.loadPullRequestCommits(pr) { result ->
                if (disposed || commitKey != key) return@loadPullRequestCommits
                commitLookup = null
                commitChoices = result.getOrDefault(emptyList())
                commitSelector.text = if (result.isFailure) "Commits unavailable ▾" else "${commitChoices.size} commits ▾"
                commitSelector.toolTipText = result.exceptionOrNull()?.message ?: "Show all PR changes or one commit"
                commitSelector.isEnabled = !service.state.busy
            }
        } else commitSelector.isEnabled = commitLookup == null && !state.busy
        commitCaption.isVisible = commitChanges != null
        commitCaption.text = commitChanges?.commit?.subject.orEmpty()
        commitCaption.toolTipText = "Historical commit diff · read-only; choose All commits to review and comment"
    }
    private fun showCommitPicker() {
        if (service.state.busy) return
        if (commitChoices.isEmpty()) { commitKey = null; updateCommits(service.state); return }
        val panel = CreationCommitPicker(commitChoices, commitChanges?.afterSha) { commit ->
            commitPopup?.cancel()
            val key = commitKey
            if (commit == null) {
                commitChanges = null; commitSelector.text = "${commitChoices.size} commits ▾"
                render(service.state); return@CreationCommitPicker
            }
            val repo = service.state.repository ?: return@CreationCommitPicker
            service.task("Loading commit ${commit.shortSha}", { token ->
                token.check()
                if (service.demo) CreationDiffPreview(null, commit.sha, service.state.snapshot!!.files, commit)
                else PullRequestCommits(service.github(repo), repo).changes(commit)
            }) { changes ->
                if (disposed || key != commitKey) return@task
                commitChanges = changes; commitSelector.text = "${commit.shortSha} ▾"
                render(service.state)
            }
        }
        commitPopup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel.search.textEditor)
            .setRequestFocus(true).setResizable(true).setMovable(false).createPopup().apply {
                com.intellij.openapi.util.Disposer.register(service.project, this)
                showUnderneathOf(commitSelector)
            }
    }
    private fun openSelectedDiff(file: ChangedFile, focus: Boolean = false) {
        val changes = commitChanges ?: run { service.openDiff(file, focus); return }
        if (service.state.busy) return
        val repo = service.state.repository ?: return
        val pr = service.state.snapshot?.pr ?: return
        val key = commitKey
        service.task("Loading commit diff", { token ->
            token.check()
            if (service.demo) DemoData.contents(file) else PullRequestCommits(service.github(repo), repo).content(changes, file)
        }) { (before, after) ->
            if (disposed || commitKey != key || commitChanges !== changes) return@task
            val factory = com.intellij.diff.DiffContentFactory.getInstance()
            val type = com.intellij.openapi.fileTypes.FileTypeManager.getInstance().getFileTypeByFileName(file.path)
            val request = com.intellij.diff.requests.SimpleDiffRequest("PR #${pr.number} · ${changes.afterSha.take(7)} · ${file.path}",
                factory.create(before, type), factory.create(after, type), changes.beforeSha?.take(7) ?: "Empty tree", changes.afterSha.take(7))
            request.putUserData(com.intellij.diff.util.DiffUserDataKeys.FORCE_READ_ONLY, true)
            com.intellij.diff.DiffManager.getInstance().showDiff(service.project, request)
        }
    }
    private fun selectedFile() = ((tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? FileTreeEntry)?.file
    private fun render(state: WorkspaceState) {
        operationProgress.isVisible = state.busy
        operationStatus.isVisible = state.busy
        operationStatus.text = state.message
        operationStatus.toolTipText = state.message
        operationStatus.icon = if (state.busy) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        val animationChanged = aiAnimation.isRunning != state.aiReviewRunning || analyzeAnimation.isRunning != (state.analyzingThread != null)
        aiAnimation.update(state.aiReviewRunning)
        analyzeAnimation.update(state.analyzingThread != null)
        if (animationChanged) toolbar?.updateActionsImmediately()
        val s = state.snapshot ?: return
        updateCommits(state)
        val allDrafts = service.drafts()
        val indicators = if (commitChanges == null) fileCommentIndicators(s, allDrafts) else emptyMap()
        (tree.cellRenderer as ChangedFilesRenderer).let { renderer ->
            if (renderer.comments != indicators) { renderer.comments = indicators; tree.repaint() }
        }
        val displayedFiles = commitChanges?.files ?: s.files
        heading.update(s.pr, displayedFiles.size)
        resolveBasePull(state)
        // Viewed flags do not affect the tree presentation; preserve expansion when they change.
        val treeFiles = displayedFiles.map { it.copy(viewed = null) }
        if (renderedPr != s.pr.number || renderedFiles != treeFiles) {
            updatingTree = true
            tree.model = DefaultTreeModel(changedFilesRoot(treeFiles))
            var row = 0; while (row < tree.rowCount) { tree.expandRow(row); row++ }
            renderedFiles = treeFiles; renderedPr = s.pr.number
            updatingTree = false
        }
        if (commitChanges == null && selectedFile()?.path != state.selectedDiffPath) {
            updatingTree = true
            val root = tree.model.root as DefaultMutableTreeNode
            val node = root.depthFirstEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>()
                .firstOrNull { (it.userObject as? FileTreeEntry)?.file?.path == state.selectedDiffPath && state.selectedDiffPath != null }
            tree.selectionPath = node?.let { TreePath(it.path) }
            updatingTree = false
        }
        checks.update(s.checks)
        val pendingComments = pendingReviewComments(s, allDrafts)
        draftCount.text = pendingComments.text
        draftCount.isVisible = pendingComments.total > 0
        draftCount.toolTipText = pendingComments.description
        draftCount.accessibleContext.accessibleName = draftCount.toolTipText
        val publishing = state.busy && state.message == "Publishing review"
        publishReview.text = if (publishing) "Publishing…" else "Submit review"
        publishReview.icon = if (publishing) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        publishReview.disabledIcon = publishReview.icon
        publishReview.isEnabled = !state.busy && !state.offline
        postPullRequest.isVisible = s.pr.draft && s.pr.state == "open"
        (postPullRequest.parent as? JComponent)?.isVisible = postPullRequest.isVisible
        postPullRequest.isEnabled = !state.busy && !state.offline
        val posting = state.busy && state.message == "Marking PR ready"
        postPullRequest.text = if (posting) "Posting…" else "Post Pull Request"
        postPullRequest.icon = if (posting) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        postPullRequest.disabledIcon = postPullRequest.icon
    }
    override fun dispose() { disposed = true; commitLookup?.cancel(); commitPopup?.cancel(); aiAnimation.dispose(); analyzeAnimation.dispose(); baseLookup?.cancel(); baseMenu?.cancel(); unsubscribe() }
}
