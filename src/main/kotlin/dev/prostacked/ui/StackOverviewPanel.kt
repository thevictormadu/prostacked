package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ide.DataManager
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

internal class StackOverviewPanel(private val service: WorkspaceService) : JPanel(BorderLayout()), Disposable {
    private val actions = StackWorkspaceActions(service)
    private var pendingSelection: String? = null
    private val listModel = DefaultListModel<StackDisplayRow>()
    private val list = JBList(listModel).apply {
        cellRenderer = StackLayerRenderer(); selectionMode = ListSelectionModel.SINGLE_SELECTION; fixedCellWidth = 0
        emptyText.text = "Select a stack to see its layers"
    }
    private val heading = JBLabel().apply {
        font = font.deriveFont(java.awt.Font.BOLD, font.size2D + 1)
        putClientProperty("html.disable", true)
    }
    private val summary = JBLabel()
    private val progress = JBLabel()
    private val cancel = ActionLink("Cancel").apply { addActionListener { service.cancel() } }
    private val progressRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply { add(progress); add(cancel, BorderLayout.EAST) }
    private val notice = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        background = JBColor(0xE9F0FD, 0x253756); border = JBUI.Borders.empty(10)
    }
    private val note = JBLabel()
    private val repairMessage = prose("").apply { border = JBUI.Borders.empty() }
    private val repairLink = ActionLink("Review and repair").apply {
        autoHideOnDisable = false
        addActionListener { service.state.stack?.let { WorkspaceActions(service).restoreRemoteStack(it) } }
    }
    private val repairBanner = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        background = JBColor(0xFFF4D6, 0x453922)
        border = JBUI.Borders.empty(10)
        add(JBLabel("Stack history is inconsistent", AllIcons.General.Warning, SwingConstants.LEADING).apply {
            font = font.deriveFont(java.awt.Font.BOLD)
        }, BorderLayout.NORTH)
        add(repairMessage)
        add(repairLink, BorderLayout.SOUTH)
    }
    private val continueRebase = ActionLink("Continue rebase").apply {
        autoHideOnDisable = false; addActionListener { service.state.stack?.let { actions.operation(it, "continue") } }
    }
    private val abortRebase = ActionLink("Abort rebase…").apply {
        autoHideOnDisable = false; addActionListener { service.state.stack?.let { actions.operation(it, "abort") } }
    }
    private val recoveryMessage = prose("")
    private val recovery = JPanel(BorderLayout()).apply {
        add(recoveryMessage)
        add(row(ActionLink("Resolve conflicts…") { service.openConflictTools(this@StackOverviewPanel) }, continueRebase, abortRebase), BorderLayout.SOUTH)
    }
    private val rebaseLink = ActionLink("Rebase whole stack").apply {
        autoHideOnDisable = false
        addActionListener { service.state.stack?.let { actions.operation(it, "rebase") } }
    }
    private val reviewButton = button("Review PR", ::review)
    private val checkoutButton = button("Checkout branch…", ::checkout)
    private fun review() {
        val stack = service.state.stack ?: return
        val layer = list.selectedValue?.details?.layer ?: return
        if (layer.pr != null && !service.state.busy) service.reviewLayer(stack, layer)
    }
    private fun openSelection() {
        if (list.selectedValue?.details?.layer?.pr != null) review() else checkout()
    }
    private fun updateLayerActions() {
        val number = list.selectedValue?.details?.layer?.pr
        reviewButton.text = number?.let { "Review PR #$it" } ?: "Review PR"
        reviewButton.isVisible = number != null
        reviewButton.isEnabled = !service.state.busy
        checkoutButton.isEnabled = !service.state.busy && !service.state.offline && !rebasePaused() && list.selectedValue != null
        checkoutButton.toolTipText = list.selectedValue?.let { "Switch the working tree to ${it.branch}" }
    }
    private val toolbar: ActionToolbar
    private val unsubscribe: () -> Unit
    private fun selected() = list.selectedValue?.takeUnless { it.base }?.branch
    private fun rebasePaused() = hasPausedStackRebase(service.state)
    private fun historyBlocked() = service.state.let { it.stackDetails?.stack == it.stack && it.stackDetails?.needsRepair == true }
    private fun canOperate() = !historyBlocked() && !service.state.busy && !service.state.offline && !rebasePaused() && service.state.stack?.layers?.any { it.branch == service.state.branch } == true
    init {
        val group = DefaultActionGroup()
        fun action(text: String, description: String, icon: Icon, enabled: () -> Boolean = { !service.state.busy }, run: (AnActionEvent) -> Unit) {
            group.add(object : DumbAwareAction(text, description, icon), TooltipDescriptionProvider {
                init {
                    if (text == "Add layer" || text == "Sync stack…" || text == "Push stack" || text == "Rebase…")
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
        action("Add layer", "Choose or create a branch above the top layer; checks out the new layer.", AllIcons.Vcs.Branch, { !service.state.busy && !rebasePaused() && !historyBlocked() }) { service.state.stack?.let(actions::add) }
        action("Push stack", "Push the stack, create missing PRs, and choose which PRs are ready for review.", AllIcons.Actions.Upload, ::canOperate) { service.state.stack?.let { actions.operation(it, "push") } }
        action("Sync stack…", "Fetch, rebase, push and synchronize the stack with GitHub. Check out a layer first.", AllIcons.Actions.Refresh, ::canOperate) { service.state.stack?.let { actions.operation(it, "sync") } }
        action("Rebase…", "Choose whole-stack, upstack, downstack or layer-only rebase. Partial rebases start at the selected layer.", ProStackedIcons.RebaseMenu, ::canOperate, ::showRebase)
        action("More stack actions", "Merge through a layer, unstack, or continue/abort a paused rebase.", ProStackedIcons.MoreMenu, run = ::showMore)
        toolbar = ActionManager.getInstance().createActionToolbar("ProStacked.Stack", group, true).apply { targetComponent = this@StackOverviewPanel }
        notice.add(note, BorderLayout.NORTH); notice.add(rebaseLink)
        add(JPanel(BorderLayout()).apply {
            add(JPanel(BorderLayout()).apply {
                add(toolbar.component)
            }, BorderLayout.NORTH)
            add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(8))).apply {
                border = JBUI.Borders.empty(6, 10, 8, 10); add(heading); add(summary); add(progressRow); add(recovery); add(repairBanner); add(notice)
            })
        }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { border = JBUI.Borders.empty() })
        add(row(reviewButton, checkoutButton), BorderLayout.SOUTH)
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && index >= 0 && list.getCellBounds(index, index).contains(e.point)) openSelection()
            }
        })
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openSelection")
        list.actionMap.put("openSelection", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) = openSelection() })
        list.addListSelectionListener { updateLayerActions(); toolbar.updateActionsImmediately() }
        unsubscribe = service.listen(::render)
    }
    private fun checkout() {
        if (!checkoutButton.isEnabled) return
        val row = list.selectedValue ?: return
        service.checkoutLayer(row.details?.layer ?: StackLayer(row.branch, null))
    }
    private fun popup(event: AnActionEvent, title: String, entries: List<Triple<String, Boolean, () -> Unit>>) {
        val group = DefaultActionGroup()
        entries.forEach { (text, enabled, run) -> group.add(object : DumbAwareAction(text) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled }
            override fun actionPerformed(e: AnActionEvent) = run()
        }) }
        val anchor = (event.inputEvent?.component as? JComponent)
            ?.takeIf { it.isShowing && SwingUtilities.isDescendingFrom(it, toolbar.component) }
            ?: toolbar.component
        JBPopupFactory.getInstance().createActionGroupPopup(title, group, DataManager.getInstance().getDataContext(this),
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true).showUnderneathOf(anchor)
    }
    private fun showRebase(event: AnActionEvent) {
        val stack = service.state.stack ?: return
        popup(event, "Rebase stack", StackRebaseMode.entries.map { mode ->
            Triple(mode.label, canOperate() && (mode !in setOf(StackRebaseMode.UPSTACK, StackRebaseMode.DOWNSTACK) || selected() != null)) {
                actions.operation(stack, "rebase", mode, selected())
            }
        })
    }
    private fun showMore(event: AnActionEvent) {
        val stack = service.state.stack ?: return
        val legacy = WorkspaceActions(service)
        val layer = list.selectedValue?.details?.layer
        popup(event, "Stack actions", listOf(
            Triple("Restore interrupted modification…", !service.state.busy && service.state.repository?.let { java.nio.file.Files.isRegularFile(service.git(it).commonDir().resolve("prostacked-modify.json")) } == true) { legacy.restoreStackModification() },
            Triple("Modify stack…", canOperate()) { legacy.modifyStack(stack) },
            Triple("Repair stack…", true) { legacy.restoreRemoteStack(stack) },
            Triple("Merge through selected layer…", canOperate() && service.state.stackDetailsError == null && canMergeThrough(stack, service.state.stackDetails, layer?.pr)) { layer?.pr?.let { legacy.mergeStack(stack, it) } },
            Triple("Continue rebase", !service.state.busy && rebasePaused()) { actions.operation(stack, "continue") },
            Triple("Abort rebase…", !service.state.busy && rebasePaused()) { actions.operation(stack, "abort") },
            Triple("Unstack…", canOperate()) { actions.unstack(stack) }))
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
                historyBlocked() -> service.stackActionUnavailable("Repair the stack history before rebasing.")
                service.state.stackDetailsError != null -> service.stackActionUnavailable("Refresh stack details before rebasing.")
                canOperate() -> actions.operation(stack, "rebase")
                else -> service.stackActionUnavailable("Check out a layer of this stack and retry the rebase.")
            }
        }
    }

    private fun render(state: WorkspaceState) {
        previewResolution(state)
        val stack = state.stack ?: return
        val details = state.stackDetails?.takeIf { it.stack == stack }
        val rows = stackDisplayRows(stack, details, state.branch)
        if (listModel.elements().toList() != rows || state.stackSelection != pendingSelection) {
            val selection = if (state.stackSelection != pendingSelection && state.stackSelection != null) state.stackSelection
                else list.selectedValue?.branch ?: state.branch
            pendingSelection = state.stackSelection
            listModel.clear(); rows.forEach(listModel::addElement)
            rows.firstOrNull { it.branch == selection }?.let { list.setSelectedValue(it, false) }
        }
        val drafts = details?.layers?.count { it.draft == true }
        heading.text = stack.number?.let { "#$it" } ?: "Local stack"
        summary.text = "${stack.layers.size} layers on ${stack.base}" + (drafts?.let { " · $it drafts" } ?: "")
        summary.foreground = JBColor.GRAY
        progressRow.isVisible = state.busy || state.stackDetailsError != null
        cancel.isVisible = state.busy
        progress.text = (if (state.busy) state.message else state.stackDetailsError).orEmpty().lineSequence().firstOrNull().orEmpty()
        progress.toolTipText = if (state.busy) state.message else state.stackDetailsError
        progress.icon = if (state.busy) com.intellij.ui.AnimatedIcon.Default.INSTANCE else AllIcons.General.Error
        recovery.isVisible = rebasePaused()
        if (recovery.isVisible) recoveryMessage.text = "Stack rebase paused on ${details?.pausedBranch ?: state.branch}. Current checkout: ${state.branch}. Resolve and stage conflicts before continuing."
        continueRebase.isEnabled = !state.busy; abortRebase.isEnabled = !state.busy
        val firstBehind = details?.layers?.firstOrNull { it.needsRebase == true }
        val issues = details?.layers.orEmpty().mapNotNull { it.repairReason }
        repairBanner.isVisible = issues.isNotEmpty() && !recovery.isVisible
        if (repairBanner.isVisible) {
            repairMessage.text = issues.singleOrNull() ?: "${issues.size} layers have inconsistent ancestry. Review the affected branches before continuing."
            repairLink.isEnabled = !state.busy
        }
        notice.isVisible = !repairBanner.isVisible && !recovery.isVisible && (firstBehind != null || details?.warning != null)
        val parent = firstBehind?.let { val i = stack.layers.indexOfFirst { layer -> layer.branch == it.layer.branch }; if (i <= 0) stack.base else stack.layers[i - 1].branch }
        note.text = details?.warning ?: firstBehind?.let { "${it.layer.branch} is behind $parent." }
        note.toolTipText = details?.warning ?: "Compared with local branches and the last-fetched remote base. Refresh your Git refs for newer remote commits."
        rebaseLink.isVisible = !repairBanner.isVisible && firstBehind != null; rebaseLink.isEnabled = canOperate()
        updateLayerActions()
        toolbar.updateActionsImmediately()
    }
    override fun dispose() { unsubscribe() }
}
