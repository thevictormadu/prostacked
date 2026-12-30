package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ide.DataManager
import com.intellij.ui.JBColor
import com.intellij.ui.PopupHandler
import com.intellij.ui.components.*
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Rectangle
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.datatransfer.StringSelection
import javax.swing.*

private fun WorkspaceState.repositoryBrowserUrl(): String? {
    val repo = repository ?: return null
    return pulls.firstOrNull { it.url.startsWith("https://") && it.url.endsWith("/${repo.slug}/pull/${it.number}") }
        ?.url?.substringBeforeLast("/pull/") ?: "https://github.com/${repo.slug}"
}

internal fun WorkspaceState.stackBrowserUrl(target: PrStack? = stack): String? {
    val number = target?.number ?: return null
    return repositoryBrowserUrl()?.let { "$it/stack/$number" }
}

/** Every PR in the stack, including ones hidden by inbox filters, in review order from the first layer up. */
internal fun WorkspaceState.stackPullRequestUrls(target: PrStack? = stack): List<String> {
    if (target == null) return emptyList()
    val repository = repositoryBrowserUrl() ?: return emptyList()
    val layers = stackDetails?.takeIf { it.stack == target }?.layers?.map { it.layer } ?: target.layers
    return layers.mapNotNull { it.pr }.distinct().map { "$repository/pull/$it" }
}

internal fun WorkspaceState.pullRequestUrl(number: Int): String? =
    pulls.firstOrNull { it.number == number }?.url?.takeIf { it.isNotBlank() } ?: repositoryBrowserUrl()?.let { "$it/pull/$number" }

internal fun copyToClipboard(text: String) = CopyPasteManager.getInstance().setContents(StringSelection(text))

internal fun updateFromGitHubText(branches: List<String>, merged: Boolean): String {
    val subject = if (branches.size == 1) "a newer version of ${branches.single()}" else "newer versions of ${branches.size} layers"
    return "GitHub has $subject." + if (merged) " It rebases the remaining layers after part of a stack merges." else ""
}

internal fun WorkspaceState.currentStackTracking(): StackTracking =
    stackDetails?.takeIf { it.stack == stack && it.branch == branch && stackDetailsError == null }
        ?.tracking ?: StackTracking.UNKNOWN

internal fun WorkspaceState.canRegisterStack(): Boolean {
    val target = stack ?: return false
    return target.number != null && !target.locallyModified && !offline && !hasPausedStackRebase(this) &&
        currentStackTracking() == StackTracking.MISSING && target.layers.any { it.branch == branch }
}

internal fun WorkspaceState.canOperateStack(): Boolean =
    !busy && !offline && !hasPausedStackRebase(this) && stackDetails?.needsRepair != true &&
        currentStackTracking() == StackTracking.TRACKED && stack?.layers?.any { it.branch == branch } == true

internal fun WorkspaceState.stackCheckoutChoices(): List<StackLayer> {
    val current = stack ?: return emptyList()
    if (offline || hasPausedStackRebase(this) || current.layers.any { it.branch == branch }) return emptyList()
    val details = stackDetails?.takeIf { it.stack == current }
    val layers = details?.layers?.map { it.layer } ?: current.layers
    return layers.asReversed().filterNot { it.state.equals("merged", true) || it.state.equals("closed", true) }
}

internal class StackOverviewPanel(private val service: WorkspaceService) : JPanel(BorderLayout()), Disposable {
    private val actions = StackWorkspaceActions(service)
    private val expandedGroups = mutableSetOf<String>()
    private var displayedStack: PrStack? = null
    private var pendingSelection: String? = null
    private val listModel = DefaultListModel<StackDisplayRow>()
    private val list = object : SoftSelectionList<StackDisplayRow>(listModel) {
        override fun getToolTipText(event: MouseEvent): String? = rendererToolTip(event.point, inherit = true)
    }.apply {
        cellRenderer = StackLayerRenderer(); selectionMode = ListSelectionModel.SINGLE_SELECTION; fixedCellWidth = 0
        emptyText.text = "Select a stack to see its layers"
    }
    private val heading = JBLabel().apply {
        font = JBFont.label().asBold()
        putClientProperty("html.disable", true)
    }
    private val stackLink = ActionLink("").apply {
        foreground = UIUtil.getLabelForeground()
        font = heading.font
        toolTipText = MenuText.GITHUB
        addActionListener { openStackInGitHub() }
    }
    private fun stackUrl() = if (service.demo) null else service.state.stackBrowserUrl()
    private fun pullRequestUrls() = if (service.demo) emptyList() else service.state.stackPullRequestUrls()
    private fun openStackInGitHub() { stackUrl()?.let { BrowserUtil.browse(it) } }

    private val summary = JBLabel().apply { font = JBUI.Fonts.smallFont() }
    private val hint = JBLabel("Double-click a layer to review · Right-click for more actions").apply {
        font = JBUI.Fonts.smallFont(); foreground = ProStackedColors.mutedText
        verticalAlignment = SwingConstants.TOP; border = JBUI.Borders.empty(10, 29, 10, 10)
    }
    private val progress = JBLabel()
    private val cancel = ActionLink("Cancel").apply { addActionListener { service.cancel() } }
    private val progressRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply { add(progress); add(cancel, BorderLayout.EAST) }
    private val pushLink = ActionLink("Push stack…").apply {
        addActionListener { service.state.stack?.let(actions::push) }
    }
    private val publishBanner = ActionBanner().apply {
        add(JBLabel("Stack changes are local. Review them before publishing."))
        add(pushLink, BorderLayout.SOUTH)
    }
    private val checkoutLink = ActionLink("Check out a layer…").apply {
        autoHideOnDisable = false
        addActionListener {
            if (service.state.canRegisterStack()) actions.checkoutStack() else showCheckoutChoices()
        }
    }
    private val checkoutMessage = JBLabel()
    private val checkoutBanner = ActionBanner().apply {
        add(checkoutMessage)
        add(checkoutLink, BorderLayout.SOUTH)
    }
    private val notice = ActionBanner()
    private val note = JBLabel()
    private val conflicts = MergeConflictBanner(onPush = { service.state.stack?.let(actions::push) }) { requestResolution() }
    private val repairMessage = prose("").apply { border = JBUI.Borders.empty() }
    private val repairLink = ActionLink("Review and repair").apply {
        autoHideOnDisable = false
        addActionListener { service.state.stack?.let { WorkspaceActions(service).restoreRemoteStack(it) } }
    }
    private val repairBanner = ActionBanner(warning = true).apply {
        add(JBLabel("Stack history is inconsistent", AllIcons.General.Warning, SwingConstants.LEADING).apply {
            font = JBFont.label().asBold()
        }, BorderLayout.NORTH)
        add(repairMessage)
        add(repairLink, BorderLayout.SOUTH)
    }
    private val updateMessage = prose("").apply { border = JBUI.Borders.empty() }
    private val updateLink = ActionLink("Update from GitHub…").apply {
        autoHideOnDisable = false
        toolTipText = "Preview moving your local layers to GitHub's versions. Unpushed commits are kept on top."
        addActionListener { service.state.stack?.let { WorkspaceActions(service).restoreRemoteStack(it) } }
    }
    private val updateBanner = ActionBanner(warning = true).apply {
        add(updateMessage)
        add(updateLink, BorderLayout.SOUTH)
    }
    private val continueRebase = ActionLink("Continue rebase").apply {
        autoHideOnDisable = false; addActionListener { service.state.stack?.let { actions.operation(it, "continue") } }
    }
    private val abortRebase = ActionLink("Abort rebase…").apply {
        autoHideOnDisable = false; addActionListener { service.state.stack?.let { actions.operation(it, "abort") } }
    }
    private val recoveryMessage = dialogParagraph("")
    private val recovery = ActionBanner(warning = true).apply {
        add(recoveryMessage)
        add(row(ActionLink("Resolve conflicts…") { service.openConflictTools(this@StackOverviewPanel) }, continueRebase, abortRebase).apply { isOpaque = false }, BorderLayout.SOUTH)
    }
    private val rebaseLink = ActionLink("Rebase whole stack").apply {
        autoHideOnDisable = false
        addActionListener { service.state.stack?.let { actions.operation(it, "rebase") } }
    }
    private fun review() {
        val stack = service.state.stack ?: return
        val layer = list.selectedValue?.details?.layer ?: return
        if (layer.pr != null && !service.state.busy) service.reviewLayer(stack, layer)
    }
    private fun openSelection() {
        val row = list.selectedValue ?: return
        when {
            row.mergedCount > 0 -> {
                if (!expandedGroups.add(row.branch)) expandedGroups.remove(row.branch)
                render(service.state)
            }
            row.details?.layer?.pr != null -> review()
            else -> checkout()
        }
    }
    private fun canCheckout() = !service.state.busy && !service.state.offline && !rebasePaused()

    private fun showLayerMenu(index: Int, x: Int, y: Int) {
        val target = listModel.getElementAt(index)
        if (target.mergedCount > 0) return
        list.selectedIndex = index
        val stack = service.state.stack ?: return
        fun still(enabled: () -> Boolean) = { list.selectedValue == target && enabled() }
        fun publishable() = service.state.let { state ->
            layerPullRequest(stack, state.stackDetails, target.branch, state.pulls, state.repository?.slug.orEmpty())
        }
        val number = target.details?.layer?.pr
        showContextMenu("ProStacked.StackLayer", list, java.awt.Point(x, y)) {
            PullRequestMenu(target.branch, number?.let(service.state::pullRequestUrl), still { !service.state.busy },
                if (number == null) null else ::review, still(::canCheckout), ::checkout).addTo(this) {
                if (!target.base) publishable()?.let { layer ->
                    item("Push and create PR…" + layer.blocker?.let { " ($it)" }.orEmpty(), AllIcons.Actions.Upload, still {
                        service.state.let { !it.busy && !it.offline && !service.demo && it.stack == stack } && publishable()?.blocker == null
                    }) { publishable()?.takeIf { it.blocker == null }?.let { service.tabs?.openLayerCreation(it) } }
                }
            }
            if (!target.base) {
                separator()
                foldItems(stack, target.branch).forEach { entry -> item(entry.text, null, still { entry.enabled }, entry.run) }
            }
        }
    }

    private val toolbar: ActionToolbar
    private val unsubscribe: () -> Unit
    private fun selected() = list.selectedValue?.details?.layer?.branch
    private fun rebasePaused() = hasPausedStackRebase(service.state)
    private fun historyBlocked() = service.state.let { it.stackDetails?.stack == it.stack && it.stackDetails?.needsRepair == true }
    private fun canOperate() = service.state.canOperateStack()
    init {
        val group = DefaultActionGroup()
        fun action(text: String, description: String, icon: Icon, enabled: () -> Boolean = { !service.state.busy }, run: (AnActionEvent) -> Unit) {
            group.add(object : DumbAwareAction(text, description, icon), TooltipDescriptionProvider {
                init {
                    // Only the primary action keeps its label so the toolbar fits narrow tool windows.
                    if (text == "Push stack…")
                        templatePresentation.putClientProperty(com.intellij.openapi.actionSystem.ex.ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
                }
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    val running = service.state.busy && stackToolbarRunning(text, service.state.operationLabel)
                    e.presentation.isEnabled = enabled(); e.presentation.description = description
                    e.presentation.icon = if (running) com.intellij.ui.AnimatedIcon.Default.INSTANCE else icon
                }
                override fun actionPerformed(e: AnActionEvent) = run(e)
            })
        }
        action("Add layer…", "Choose or create a branch above the top layer; checks out the new layer.", AllIcons.Vcs.Branch, ::canOperate) { service.state.stack?.let(actions::add) }
        action("Push stack…", "Push the stack, create missing PRs, and choose which PRs are ready for review.", AllIcons.Actions.Upload, ::canOperate) { service.state.stack?.let { actions.operation(it, "push") } }
        action("Sync stack…", "Fetch, rebase, push and synchronize the stack with GitHub. Check out a layer first.", AllIcons.Actions.CheckOut, ::canOperate) { service.state.stack?.let { actions.operation(it, "sync") } }
        action("Rebase…", "Choose whole-stack, upstack, downstack or layer-only rebase. Partial rebases start at the selected layer.", ProStackedIcons.RebaseMenu, ::canOperate, ::showRebase)
        action("More stack actions", "Merge, fold, modify, or repair the stack and manage paused rebases.", ProStackedIcons.MoreMenu, run = ::showMore)
        toolbar = ActionManager.getInstance().createActionToolbar("ProStacked.Stack", group, true).apply { targetComponent = this@StackOverviewPanel }
        notice.add(note, BorderLayout.NORTH); notice.add(rebaseLink)
        add(JPanel(BorderLayout()).apply {
            add(JPanel(BorderLayout()).apply {
                add(toolbar.component)
            }, BorderLayout.NORTH)
            add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(8))).apply {
                border = JBUI.Borders.empty(6, 10, 8, 10)
                add(JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
                    add(JPanel(BorderLayout()).apply {
                        add(heading, BorderLayout.WEST)
                        add(stackLink)
                    }, BorderLayout.WEST)
                    add(summary.apply { horizontalAlignment = SwingConstants.RIGHT })
                })
                add(progressRow); add(recovery); add(updateBanner); add(conflicts.panel); add(repairBanner); add(checkoutBanner); add(notice); add(publishBanner)
            })
        }, BorderLayout.NORTH)
        add(JBScrollPane(object : JPanel(BorderLayout()), Scrollable {
            init {
                add(list, BorderLayout.NORTH)
                add(hint, BorderLayout.CENTER)
            }
            override fun getBackground(): java.awt.Color? = if (list == null) super.getBackground() else list.background
            override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
            override fun getScrollableUnitIncrement(visible: Rectangle, orientation: Int, direction: Int) = list.getScrollableUnitIncrement(visible, orientation, direction)
            override fun getScrollableBlockIncrement(visible: Rectangle, orientation: Int, direction: Int) = visible.height
            override fun getScrollableTracksViewportWidth() = true
            override fun getScrollableTracksViewportHeight() = parent is JViewport && parent.height > preferredSize.height
        }).apply { border = JBUI.Borders.empty() })
        list.addMouseListener(object : PopupHandler() {
            override fun invokePopup(component: java.awt.Component, x: Int, y: Int) {
                val index = list.locationToIndex(java.awt.Point(x, y))
                if (index >= 0 && list.getCellBounds(index, index)?.contains(x, y) == true) showLayerMenu(index, x, y)
            }
        })
        list.inputMap.put(KeyStroke.getKeyStroke("shift F10"), "layerMenu")
        list.inputMap.put(KeyStroke.getKeyStroke("CONTEXT_MENU"), "layerMenu")
        list.actionMap.put("layerMenu", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) {
                val index = list.selectedIndex
                if (index < 0) return
                list.ensureIndexIsVisible(index)
                val bounds = list.getCellBounds(index, index) ?: return
                showLayerMenu(index, JBUI.scale(20), bounds.y + bounds.height / 2)
            }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (!SwingUtilities.isLeftMouseButton(e) || index < 0 || !list.getCellBounds(index, index).contains(e.point)) return
                val clicks = if (listModel[index].mergedCount > 0) 1 else 2
                if (e.clickCount == clicks) {
                    list.selectedIndex = index
                    openSelection()
                }
            }
        })
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openSelection")
        list.actionMap.put("openSelection", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) = openSelection() })
        list.addListSelectionListener { toolbar.updateActionsAsync() }
        unsubscribe = service.listen(::render)
    }
    private fun checkout() {
        if (!canCheckout()) return
        val row = list.selectedValue ?: return
        if (row.mergedCount > 0) return
        service.checkoutLayer(row.details?.layer ?: StackLayer(row.branch, null))
    }
    private class MenuItem(val text: String, val enabled: Boolean, val icon: Icon? = null, val run: () -> Unit)

    private fun foldItems(stack: PrStack, branch: String?) = StackFold.entries.map { fold ->
        fun available(): Boolean {
            val state = service.state
            val details = state.stackDetails ?: return false
            return !service.demo && canOperate() && state.stack == stack && details.stack == stack &&
                state.stackDetailsError == null && selected() == branch &&
                fold.plan(stack.copy(layers = details.layers.map { it.layer }), branch) != null
        }
        MenuItem(fold.label, available()) {
            if (available()) actions.fold(stack, fold, requireNotNull(branch))
        }
    }

    private fun popup(event: AnActionEvent, title: String, vararg sections: List<MenuItem>) {
        val anchor = (event.inputEvent?.component as? JComponent)
            ?.takeIf { it.isShowing && SwingUtilities.isDescendingFrom(it, toolbar.component) }
            ?: toolbar.component
        popup(anchor, title, *sections)
    }

    private fun showCheckoutChoices() {
        val state = service.state
        val layers = state.stackCheckoutChoices()
        if (!canCheckout() || layers.isEmpty()) return
        popup(checkoutLink, "Check out a layer", layers.map { layer ->
            val label = layer.pr?.let { "#$it  ${layer.branch}" } ?: layer.branch
            MenuItem(label, true) {
                val current = service.state
                if (canCheckout() && current.repository == state.repository && current.stack == state.stack &&
                    current.stackCheckoutChoices().any { it.branch == layer.branch && it.pr == layer.pr }) {
                    service.checkoutLayer(layer, trackStack = !service.demo && state.stack?.number != null && !state.stack.locallyModified)
                }
            }
        })
    }

    private fun popup(anchor: JComponent, title: String, vararg sections: List<MenuItem>) {
        val group = DefaultActionGroup()
        sections.forEachIndexed { index, section ->
            if (index > 0) group.addSeparator()
            section.forEach { item ->
                group.add(object : DumbAwareAction(item.text, null, item.icon) {
                    override fun getActionUpdateThread() = ActionUpdateThread.EDT
                    override fun update(e: AnActionEvent) { e.presentation.isEnabled = item.enabled }
                    override fun actionPerformed(e: AnActionEvent) = item.run()
                })
            }
        }
        JBPopupFactory.getInstance().createActionGroupPopup(title, group, DataManager.getInstance().getDataContext(this),
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true).showUnderneathOf(anchor)
    }
    private fun showRebase(event: AnActionEvent) {
        val stack = service.state.stack ?: return
        popup(event, "Rebase stack", StackRebaseMode.entries.map { mode ->
            MenuItem(mode.label, canOperate() && (mode !in setOf(StackRebaseMode.UPSTACK, StackRebaseMode.DOWNSTACK) || selected() != null)) {
                actions.operation(stack, "rebase", mode, selected())
            }
        })
    }
    private fun showMore(event: AnActionEvent) {
        val stack = service.state.stack ?: return
        val legacy = WorkspaceActions(service)
        val layer = list.selectedValue?.details?.layer
        val interrupted = service.state.repository?.let {
            StackModification(it, service.runner).interrupted()
        } == true
        popup(event, "Stack actions",
            listOf(
                MenuItem(MenuText.GITHUB, stackUrl() != null, MenuIcons.GitHub, ::openStackInGitHub),
                MenuItem(MenuText.COPY_STACK, stackUrl() != null, MenuIcons.Copy) { stackUrl()?.let(::copyToClipboard) },
                MenuItem(MenuText.COPY_ALL_PRS, pullRequestUrls().isNotEmpty(), MenuIcons.Copy) {
                    copyToClipboard(pullRequestUrls().joinToString("\n"))
                }
            ),
            listOfNotNull(
                service.state.mergeEntireStackBlocker().let { blocker ->
                    MenuItem(mergeEntireStackText(blocker), blocker == null) {
                        // Another tab or a refresh may have changed the stack while the menu was open.
                        if (service.state.stack == stack && service.state.mergeEntireStackBlocker() == null)
                            lastUnmergedLayer(stack, service.state.stackDetails)?.pr?.let { legacy.mergeStack(stack, it) }
                    }
                },
                mergeUpToText(stack, service.state.stackDetails, layer)?.let { text ->
                    MenuItem(text, service.state.canMergeUpTo(layer?.pr)) { layer?.pr?.let { legacy.mergeStack(stack, it) } }
                }
            ),
            foldItems(stack, layer?.branch) + MenuItem("Modify stack…", canOperate()) { legacy.modifyStack(stack) },
            listOf(
                MenuItem("Continue rebase", !service.state.busy && rebasePaused()) { actions.operation(stack, "continue") },
                MenuItem("Abort rebase…", !service.state.busy && rebasePaused()) { actions.operation(stack, "abort") }
            ),
            listOf(
                MenuItem("Repair stack…", true) { legacy.restoreRemoteStack(stack) },
                MenuItem("Restore interrupted modification…", !service.state.busy && interrupted) { legacy.restoreStackModification() }
            ),
            listOf(MenuItem("Unstack…", canOperate()) { actions.unstack(stack) })
        )
    }
    private var resolutionRequested = false

    fun requestResolution() {
        resolutionRequested = true
        previewResolution(service.state)
    }

    private fun previewResolution(state: WorkspaceState) {
        if (!resolutionRequested || state.busy) return
        val stack = state.stack ?: return
        if (state.stackDetails == null && state.stackDetailsError == null) return
        resolutionRequested = false
        SwingUtilities.invokeLater {
            if (!isShowing || service.state.stack != stack || service.state.busy) return@invokeLater
            when {
                rebasePaused() -> service.openConflictTools(this)
                service.state.stackDetails?.newerOnGitHub?.isNotEmpty() == true -> WorkspaceActions(service).restoreRemoteStack(stack)
                historyBlocked() -> service.stackActionUnavailable("Repair the stack history before rebasing.")
                service.state.stackDetailsError != null -> service.stackActionUnavailable("Refresh stack details before rebasing.")
                // Another rebase would change nothing; GitHub is waiting for the resolved branches.
                service.state.stackDetails?.conflictsNeedPush == true && canOperate() -> actions.push(stack)
                canOperate() -> actions.operation(stack, "rebase")
                service.state.canRegisterStack() -> service.stackActionUnavailable("Check out the stack to set up local tracking before rebasing.")
                else -> service.stackActionUnavailable("Check out a layer of this stack and retry the rebase.")
            }
        }
    }

    private fun render(state: WorkspaceState) {
        previewResolution(state)
        val stack = state.stack ?: return
        val details = state.stackDetails?.takeIf { it.stack == stack }
        if (displayedStack?.let { sameStack(it, stack) } != true) {
            expandedGroups.clear()
            pendingSelection = null
        }
        displayedStack = stack
        val rows = stackOverviewRows(stackDisplayRows(stack, details, state.branch), expandedGroups)
        if (listModel.elements().toList() != rows || state.stackSelection != pendingSelection) {
            val selection = if (state.stackSelection != pendingSelection && state.stackSelection != null) state.stackSelection
                else list.selectedValue?.branch ?: state.branch
            pendingSelection = state.stackSelection
            listModel.clear(); rows.forEach(listModel::addElement)
            // The base can't be reviewed or operated on, so fall back to the top layer.
            (rows.firstOrNull { it.branch == selection && !it.base } ?: rows.firstOrNull { !it.base && it.mergedCount == 0 })
                ?.let { list.setSelectedValue(it, false) }
        }
        heading.text = stack.number?.let { "Stack #$it" } ?: "Local stack"
        stackLink.text = heading.text
        stackLink.isVisible = stackUrl() != null
        heading.isVisible = !stackLink.isVisible
        summary.text = stackSummary(stack, details, stackDisplayRows(stack, details, state.branch))
        hint.isVisible = rows.any { !it.base }
        summary.toolTipText = summary.text
        summary.foreground = JBColor.GRAY
        progressRow.isVisible = state.busy || state.stackDetailsError != null
        cancel.isVisible = state.busy
        progress.text = (if (state.busy) state.message else state.stackDetailsError).orEmpty().lineSequence().firstOrNull().orEmpty()
        progress.toolTipText = if (state.busy) state.message else state.stackDetailsError
        progress.icon = if (state.busy) com.intellij.ui.AnimatedIcon.Default.INSTANCE else AllIcons.General.Error
        recovery.isVisible = rebasePaused()
        if (recovery.isVisible) recoveryMessage.text = "Stack rebase paused on ${details?.pausedBranch ?: state.branch}. Current checkout: ${state.branch}. Resolve and stage conflicts before continuing."
        continueRebase.isEnabled = !state.busy; abortRebase.isEnabled = !state.busy
        // Start at the lowest conflicting PR, even if a different layer is checked out.
        val needsPush = details?.conflictsNeedPush == true
        val conflict = details?.unresolvedConflict ?: details?.layers?.firstOrNull { it.hasConflicts }
        val newer = details?.newerOnGitHub.orEmpty()
        updateBanner.isVisible = newer.isNotEmpty() && !recovery.isVisible
        if (updateBanner.isVisible) updateMessage.text = updateFromGitHubText(newer.map { it.layer.branch }, details?.layers.orEmpty().any { it.layer.state == "merged" })
        updateLink.isEnabled = !state.busy && !state.offline
        conflicts.panel.isVisible = conflict != null && !recovery.isVisible && !updateBanner.isVisible
        if (conflict != null) {
            val number = conflict.layer.pr
            val base = conflict.publishedBase?.let { " with $it" }.orEmpty()
            val url = state.repositoryBrowserUrl()?.let { "$it/pull/$number" }
            conflicts.update(if (needsPush) "Conflicts are resolved locally. Push the stack to update GitHub." else "PR #$number has merge conflicts$base", url.takeUnless { service.demo },
                !service.demo && canOperate() && state.stackDetailsError == null, needsPush)
        }
        val firstBehind = details?.layers?.firstOrNull { it.needsRebase == true }
        val issues = details?.layers.orEmpty().mapNotNull { it.repairReason }
        repairBanner.isVisible = issues.isNotEmpty() && !recovery.isVisible && !state.canRegisterStack()
        if (repairBanner.isVisible) {
            repairMessage.text = issues.singleOrNull() ?: "${issues.size} layers have inconsistent ancestry. Review the affected branches before continuing."
            repairLink.isEnabled = !state.busy
        }
        val register = state.canRegisterStack()
        checkoutMessage.text = if (register) "This stack isn't tracked locally." else "Check out a layer to use stack actions."
        checkoutLink.text = if (register) "Check out stack…" else "Check out a layer…"
        checkoutBanner.isVisible = register || (!repairBanner.isVisible && state.stackCheckoutChoices().isNotEmpty())
        checkoutLink.isEnabled = canCheckout()
        publishBanner.isVisible = !checkoutBanner.isVisible && stack.locallyModified && !repairBanner.isVisible && !recovery.isVisible
        pushLink.isEnabled = canOperate()
        val warning = when (state.currentStackTracking()) {
            StackTracking.DIFFERENT -> "Local stack differs from this view. Refresh the stack."
            StackTracking.MISSING -> if (!register) "Local tracking is missing. Refresh the stack." else details?.warning
            else -> details?.warning
        }
        notice.isVisible = !repairBanner.isVisible && !updateBanner.isVisible && !recovery.isVisible && (warning != null || (conflict == null && !register && firstBehind != null))
        note.text = warning ?: firstBehind?.let { "${it.layer.branch} is behind ${it.effectiveBase ?: stack.base}." }
        note.toolTipText = warning ?: "Compared with local branches and the last-fetched remote base. Refresh your Git refs for newer remote commits."
        rebaseLink.isVisible = conflict == null && !checkoutBanner.isVisible && !repairBanner.isVisible && firstBehind != null; rebaseLink.isEnabled = canOperate()
        toolbar.updateActionsAsync()
    }
    override fun dispose() { unsubscribe() }
}
