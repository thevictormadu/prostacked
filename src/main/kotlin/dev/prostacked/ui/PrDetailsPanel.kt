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
import com.intellij.openapi.actionSystem.toolbarLayout.ToolbarLayoutStrategy
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.ui.components.*
import com.intellij.util.ui.JBFont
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
    private val actions = service.reviewActions
    private val aiAnimation = AiReviewAnimation { repaint() }
    private val aiReview = button("Review with AI", service::reviewWithAi).apply {
        icon = aiAnimation.icon
        isRequestFocusEnabled = false
        toolTipText = "Generate private draft comments for this PR"
    }
    private var toolbar: ActionToolbar? = null
    private val heading = PrDetailsHeader(
        { service.state.snapshot?.pr?.url?.takeIf(String::isNotBlank)?.let(BrowserUtil::browse) },
        ::showBaseMenu)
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
    private val previews = linkedMapOf<String, CreationDiffPreview>()
    private val commitPrefix = JBLabel("Changes from ").apply { font = JBFont.label().asBold() }
    private val older = commitArrow(AllIcons.Actions.MoveDown, "Older commit", 1)
    private val newer = commitArrow(AllIcons.Actions.MoveUp, "Newer commit", -1)
    private var commitPopup: JBPopup? = null
    private val commitSelector = ActionLink("Loading commits…").apply {
        font = JBFont.create(font, false).asPlain()
        setDropDownLinkIcon()
        autoHideOnDisable = false
        toolTipText = "Show all PR changes or inspect one commit against its first parent"
        addActionListener { showCommitPicker() }
    }
    private val commitCaption = CommitCaption()
    private val singleCommit = JBLabel().apply { isVisible = false }
    private val fileCount = JBLabel().apply {
        foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
        font = JBUI.Fonts.smallFont()
    }
    private val commitRow = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(0, 12, 8, 12)
        add(JPanel(BorderLayout()).apply {
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                add(commitPrefix); add(commitSelector); add(singleCommit); add(older); add(newer)
            })
            add(fileCount, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(commitCaption)
    }
    private val worktreeLink = ActionLink("Open PR worktree").apply {
        isVisible = false
        border = JBUI.Borders.empty(0, 12, 8, 12)
        addActionListener {
            val state = service.state
            val repo = state.repository ?: return@addActionListener
            val pr = state.snapshot?.pr ?: return@addActionListener
            otherPrWorktree(state.worktrees, pr, repo.slug, repo.root)?.let { service.openPrWorktree(it.path) }
        }
    }
    private val checks = CheckStatusPanel(service::openChecks)
    private val reviewerStatus = ReviewerStatusPanel(service::openSummary, PrConflictActions(service, this))
    private val drafts = DraftQueuePanel(service::navigateDraft, { service.navigateDraft(it, edit = true) }, service::remove) { draft, included ->
        val snapshot = service.state.snapshot ?: return@DraftQueuePanel
        val rows = currentDrafts(snapshot, service.drafts())
        service.progress.update(service.session()) { previous ->
            val choice = previous.choice(rows, snapshot.pr.headSha)
            val ids = if (included) choice.ids + draft.id else choice.ids - draft.id
            previous.remember(choice.copy(ids = ids), rows, snapshot.pr.headSha)
        }
        render(service.state)
    }
    private val reviews = PublishedCommentsPanel { entry ->
        if (!service.state.busy) {
            entry.thread?.let(service::openReviewThread) ?: service.openSummary()
        }
    }
    private val pages = JBTabbedPane()
    private var updatingTabs = false
    private val publishReview = JButton("Submit review").apply {
        addActionListener { actions.publish(this) }
        putClientProperty(com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.DEFAULT_STYLE_KEY, true)
        isOpaque = false
        toolTipText = "Choose comments, add a summary, and submit your review to GitHub"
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
    val preferredFocus: JComponent get() = if (pages.selectedIndex == 0) tree else pages

    private val createSuggestedStack = ActionLink("Create stack…").apply {
        addActionListener { service.state.snapshot?.pr?.let { pr -> basePull?.let { actions.createStackFromPull(pr, it) } } }
    }
    private val stackSuggestionText = dialogParagraph("")
    private val stackSuggestion = JPanel(BorderLayout()).apply {
        isVisible = false
        border = JBUI.Borders.empty(6, 12, 10, 12)
        add(ActionBanner().apply {
            add(stackSuggestionText, BorderLayout.NORTH)
            add(createSuggestedStack)
        })
    }
    private fun updateStackSuggestion() {
        val state = service.state
        val pr = state.snapshot?.pr
        stackSuggestion.isVisible = pr != null && state.repository?.let {
            canSuggestStack(it.slug, pr, basePull, state.stacks)
        } == true
        createSuggestedStack.isEnabled = !state.busy && !state.offline && !service.demo
        stackSuggestionText.text = basePull?.let { "This PR builds on PR #${it.number} (${it.head}). Group these dependent pull requests into a stack." }.orEmpty()
    }
    private var renderedFiles: List<ChangedFile>? = null
    private var renderedPr: Int? = null
    private var updatingTree = false
    private val unsubscribe: () -> Unit
    init {
        val group = DefaultActionGroup()
        group.add(object : DumbAwareAction("View activities and checks", null, AllIcons.Vcs.History) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = service.state.snapshot != null }
            override fun actionPerformed(e: AnActionEvent) = service.openSummary()
        })
        group.add(actions.moreActions { toolbar?.component })
        val reviewToolbar = ActionManager.getInstance().createActionToolbar("ProStacked.PrDetails", group, true).apply {
            targetComponent = this@PrDetailsPanel
            layoutStrategy = ToolbarLayoutStrategy.AUTOLAYOUT_STRATEGY
        }
        toolbar = reviewToolbar
        val toolbarRow = JPanel(java.awt.GridBagLayout()).apply {
            border = JBUI.Borders.empty(8, 12, 10, 12)
            val constraints = java.awt.GridBagConstraints().apply {
                gridy = 0
                anchor = java.awt.GridBagConstraints.CENTER
                fill = java.awt.GridBagConstraints.NONE
            }
            add(aiReview, constraints)
            constraints.insets = JBUI.insetsLeft(6)
            add(reviewToolbar.component, constraints)
            constraints.weightx = 1.0
            constraints.fill = java.awt.GridBagConstraints.HORIZONTAL
            add(Box.createHorizontalGlue(), constraints)
            constraints.weightx = 0.0
            constraints.fill = java.awt.GridBagConstraints.NONE
            add(publishReview, constraints)
        }
        // Identity first, then its status, then what you can do with it.
        add(JPanel(com.intellij.ui.components.panels.VerticalLayout(0)).apply {
            add(heading)
            add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(6))).apply {
                border = JBUI.Borders.empty(8, 12, 0, 12)
                add(checks); add(reviewerStatus)
            })
            add(toolbarRow)
            add(JSeparator())
            add(worktreeLink)
            add(stackSuggestion)
        }, BorderLayout.NORTH)
        pages.addTab("Changed files", JPanel(BorderLayout()).apply {
            add(commitRow, BorderLayout.NORTH)
            add(JBScrollPane(tree).apply { border = JBUI.Borders.empty() })
        })
        pages.addTab("Comments", reviews)
        pages.addTab("Drafts", drafts)
        pages.addChangeListener {
            if (!updatingTabs && service.state.showDrafts != (pages.selectedIndex == 2)) {
                service.change { it.copy(showDrafts = pages.selectedIndex == 2) }
            }
        }
        add(pages)
        // Swing transfers focus when the loading card gives way to the review.
        isFocusTraversalPolicyProvider = true
        focusTraversalPolicy = object : LayoutFocusTraversalPolicy() {
            override fun getDefaultComponent(container: java.awt.Container) = preferredFocus
        }
        add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(10))).apply {
            border = JBUI.Borders.empty(10, 12)
            add(operationProgress)
        }.also { footer ->
            footer.isVisible = false
            operationProgress.addPropertyChangeListener("visible") { footer.isVisible = operationProgress.isVisible }
        }, BorderLayout.SOUTH)
        tree.addTreeSelectionListener { if (!updatingTree) selectedFile()?.let { service.openDisplayedDiff(it, false) } }
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || tree.getPathForLocation(e.x, e.y) == null) return
                selectedFile()?.let { service.openDisplayedDiff(it, e.clickCount == 2) }
            }
        })
        tree.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openDiff")
        tree.actionMap.put("openDiff", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { selectedFile()?.let { service.openDisplayedDiff(it, true) } }
        })
        unsubscribe = service.listen(::render)
    }
    private fun resolveBasePull(state: WorkspaceState) {
        val pr = state.snapshot?.pr ?: return
        val key = listOf(state.repository, state.account, pr.number, pr.base, state.offline, state.pulls)
        if (key == baseLookupKey && state.pulls === baseLookupPulls) return
        baseLookup?.cancel(); baseLookupKey = key; baseLookupPulls = state.pulls
        val generation = ++baseLookupGeneration
        baseMenu?.cancel(); baseMenu = null; basePull = null
        updateStackSuggestion()
        baseLookupMessage = "Looking for a pull request…"
        heading.base.icon = com.intellij.ui.AnimatedIcon.Default.INSTANCE
        baseLookup = service.findBaseBranchPullRequest(pr) { result ->
            if (disposed || generation != baseLookupGeneration) return@findBaseBranchPullRequest
            basePull = result.getOrNull()
            updateStackSuggestion()
            heading.base.icon = null
            baseLookupMessage = when {
                result.isFailure -> "Could not look up this branch. Refresh to retry."
                basePull != null -> "Review published PR #${basePull!!.number} for ${pr.base}"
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
            add(object : DumbAwareAction("Change base…", "Choose a different base branch for this PR", AllIcons.Actions.Edit) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    e.presentation.isEnabled = active() && pr.state == "open" && !service.state.busy && !service.state.offline && !service.demo
                }
                override fun actionPerformed(e: AnActionEvent) { if (active()) actions.changeBase() }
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
    private fun commitArrow(symbol: Icon, label: String, delta: Int) = JButton(symbol).apply {
        isVisible = false
        preferredSize = JBUI.size(24, 22)
        isContentAreaFilled = false
        isBorderPainted = false
        border = JBUI.Borders.empty()
        toolTipText = label
        accessibleContext.accessibleName = label
        addActionListener {
            val index = commitChoices.indexOfFirst { it.sha == service.state.inspection?.preview?.afterSha }
            if (index >= 0) commitChoices.getOrNull(index + delta)?.let(::chooseCommit)
        }
    }

    private fun updateCommits(state: WorkspaceState) {
        val pr = state.snapshot?.pr ?: return
        val key = state.commitScope()
        if (commitKey != key) {
            commitLookup?.cancel(); commitPopup?.cancel()
            commitKey = key; commitChoices = emptyList(); previews.clear()
            commitLookup = service.loadPullRequestCommits(pr) { result ->
                if (disposed || commitKey != key) return@loadPullRequestCommits
                commitLookup = null
                commitChoices = commitsNewestFirst(result.getOrDefault(emptyList()))
                commitSelector.toolTipText = result.exceptionOrNull()?.message ?: "Show all PR changes or one commit"
                updateCommits(service.state)
            }
        }
        val preview = state.inspection?.preview
        val index = commitChoices.indexOfFirst { it.sha == preview?.afterSha }
        commitPrefix.text = if (preview == null) "Changes from " else "Changes in "
        commitSelector.text = when {
            preview != null -> preview.afterSha.take(7)
            commitLookup != null -> "Loading commits…"
            commitChoices.isEmpty() -> "Commits unavailable"
            commitChoices.size == 1 -> "1 commit"
            else -> "${commitChoices.size} commits"
        }
        commitSelector.isEnabled = commitLookup == null && !state.busy
        // With one commit, "all changes" and "that commit" are the same view, so there is nothing to choose.
        val onlyOne = preview == null && commitLookup == null && commitChoices.size == 1
        singleCommit.text = "1 commit"; singleCommit.toolTipText = commitChoices.singleOrNull()?.let { "${it.shortSha} ${it.subject}" }
        singleCommit.isVisible = onlyOne; commitSelector.isVisible = !onlyOne
        older.isVisible = preview != null
        newer.isVisible = preview != null
        older.isEnabled = !state.busy && index >= 0 && index < commitChoices.lastIndex
        newer.isEnabled = !state.busy && index > 0
        commitCaption.display(preview?.commit)
    }

    private fun chooseCommit(commit: CreationCommit?) {
        if (service.state.busy) return
        if (commit == null) {
            if (service.state.inspection != null) service.switchComparison(null)
            return
        }
        previews[commit.sha]?.let { service.switchComparison(it); return }
        val key = commitKey
        val repo = service.state.repository ?: return
        service.task("Loading commit ${commit.shortSha}", { token ->
            token.check()
            val changes = if (service.demo) CreationDiffPreview(null, commit.sha,
                service.state.snapshot?.files.orEmpty().map { it.copy(viewed = null) }, commit)
            else PullRequestCommits(service.github(repo), repo).changes(commit)
            token.check()
            changes
        }) { changes ->
            if (disposed || key != service.state.commitScope()) return@task
            if (previews.size >= 8) previews.remove(previews.keys.first())
            previews[commit.sha] = changes
            service.switchComparison(changes)
        }
    }

    private fun showCommitPicker() {
        if (service.state.busy) return
        if (commitChoices.isEmpty()) { commitKey = null; updateCommits(service.state); return }
        commitPopup = CommitPopupStep(commitChoices, service.state.inspection?.preview?.afterSha, ::chooseCommit)
            .show(service.project, commitSelector)
    }
    private fun selectedFile() = ((tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? FileTreeEntry)?.file
    private fun render(state: WorkspaceState) {
        updateStackSuggestion()
        val terminalProvider = state.snapshot?.threads?.firstNotNullOfOrNull { state.activeFixProviders[it.id] }
        operationProgress.isVisible = state.busy || terminalProvider != null
        operationStatus.isVisible = operationProgress.isVisible
        cancelOperation.isVisible = state.busy
        operationStatus.text = state.message
        operationStatus.toolTipText = state.message
        operationStatus.icon = state.activeAiProvider?.let(AiProviderBranding::icon)
            ?: if (state.busy) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        if (state.activeAiProvider != null && !state.message.contains(state.activeAiProvider.label)) {
            operationStatus.text = "${state.message} · ${state.activeAiProvider.label}"
        }
        if (!state.busy && terminalProvider != null) {
            val waiting = state.snapshot.threads.any { it.id in state.waitingFixThreads }
            operationStatus.text = if (waiting) "An AI fix may need your input in the terminal" else "Fixing with ${terminalProvider.label} in terminal…"
            operationStatus.icon = AiProviderBranding.icon(terminalProvider)
            operationStatus.toolTipText = "Follow progress in the AI terminal. A summary will appear when it reports completion."
        }
        aiAnimation.update(state.aiReviewRunning)
        aiReview.disabledIcon = aiAnimation.icon.takeIf { state.aiReviewRunning }
        aiReview.isEnabled = !state.busy && !state.offline
        aiReview.isVisible = state.aiEnabled
        aiReview.text = if (state.aiReviewRunning) "Reviewing with AI…" else "Review with AI"
        val s = state.snapshot ?: return
        val other = state.repository?.let { repo -> otherPrWorktree(state.worktrees, s.pr, repo.slug, repo.root) }
        worktreeLink.isVisible = other != null
        worktreeLink.toolTipText = other?.path?.toString()
        updateCommits(state)
        val allDrafts = service.drafts()
        val commitChanges = state.inspection?.preview
        val indicators = if (commitChanges == null) fileCommentIndicators(s, allDrafts) else emptyMap()
        (tree.cellRenderer as ChangedFilesRenderer).let { renderer ->
            if (renderer.comments != indicators) { renderer.comments = indicators; tree.repaint() }
        }
        val displayedFiles = commitChanges?.files ?: s.files
        heading.update(s.pr)
        fileCount.text = fileReviewProgress(displayedFiles)
        resolveBasePull(state)
        // Repaint status without rebuilding the model and collapsing folders.
        (tree.cellRenderer as ChangedFilesRenderer).let { renderer ->
            val statuses = displayedFiles.associate { it.path to it.viewed }
            if (renderer.viewed != statuses) { renderer.viewed = statuses; tree.repaint() }
        }
        val treeFiles = displayedFiles.map { it.copy(viewed = null) }
        if (renderedPr != s.pr.number || renderedFiles != treeFiles) {
            updatingTree = true
            tree.model = DefaultTreeModel(changedFilesRoot(treeFiles))
            var row = 0; while (row < tree.rowCount) { tree.expandRow(row); row++ }
            renderedFiles = treeFiles; renderedPr = s.pr.number
            updatingTree = false
        }
        if (selectedFile()?.path != state.displayedPath) {
            updatingTree = true
            val root = tree.model.root as DefaultMutableTreeNode
            val node = root.depthFirstEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>()
                .firstOrNull { (it.userObject as? FileTreeEntry)?.file?.path == state.displayedPath && state.displayedPath != null }
            tree.selectionPath = node?.let { TreePath(it.path) }
            updatingTree = false
        }
        checks.update(s.checks, s.pr.onlyOptionalCheckIssues)
        reviewerStatus.update(s, state, service.demo)
        val pendingComments = pendingReviewComments(s, allDrafts)
        updatingTabs = true
        try {
            if (state.showDrafts) pages.selectedIndex = 2
            else if (pages.selectedIndex == 2) pages.selectedIndex = 0
        } finally { updatingTabs = false }
        val draftRows = currentDrafts(s, allDrafts)
        drafts.authorAvatar = service::avatarUrl
        drafts.update(s, draftRows, service.progress.get(service.session()).choice(draftRows, s.pr.headSha).ids, state.busy,
            state.reviewCommentTarget?.draftId)
        reviews.update(s)
        pages.setTitleAt(1, tabTitle("Comments", publishedCommentEntries(s).size))
        pages.setTitleAt(2, tabTitle("Drafts", draftRows.size))
        val publishing = state.busy && state.message == "Publishing review"
        publishReview.text = when {
            publishing -> "Publishing…"
            pendingComments.total > 0 -> "Submit review (${pendingComments.total})"
            else -> "Submit review"
        }
        publishReview.icon = if (publishing) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        publishReview.disabledIcon = publishReview.icon
        publishReview.isEnabled = !state.busy && !state.offline
    }
    override fun dispose() { disposed = true; aiAnimation.dispose(); commitLookup?.cancel(); commitPopup?.cancel(); baseLookup?.cancel(); baseMenu?.cancel(); unsubscribe() }
}

internal fun tabTitle(name: String, count: Int) = if (count > 0) "$name ($count)" else name
