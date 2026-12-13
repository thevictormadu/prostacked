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
    private val feedbackTitle = JBLabel()
    private val feedbackBody = prose("").apply { border = JBUI.Borders.empty(); rows = 3 }
    private val feedback = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        border = JBUI.Borders.compound(JBUI.Borders.customLine(JBColor.border()), JBUI.Borders.empty(8))
        add(feedbackTitle, BorderLayout.NORTH); add(feedbackBody)
        add(row(ActionLink("View details").apply { addActionListener {
            service.state.stackFeedback?.let { showText(service.project, it.title, it.detail + "\n\n" + it.output) }
        } }, ActionLink("Open local changes") { service.openLocalChanges() }, ActionLink("Dismiss").apply { addActionListener { service.change { it.copy(stackFeedback = null) } } }), BorderLayout.SOUTH)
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
    private fun canOperate() = !service.state.busy && !service.state.offline && !rebasePaused() && service.state.stack?.layers?.any { it.branch == service.state.branch } == true
    init {
        val group = DefaultActionGroup()
        fun action(text: String, description: String, icon: Icon, enabled: () -> Boolean = { !service.state.busy }, run: (AnActionEvent) -> Unit) {
            group.add(object : DumbAwareAction(text, description, icon), TooltipDescriptionProvider {
                init {
                    if (text == "Sync stack…" || text == "Push stack" || text == "Rebase…")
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
        action("Back to stacks", "Return to the stack list.", AllIcons.Actions.Back, { true }) { service.backToStacks() }
        group.addSeparator()
        action("Add layer", "Choose or create a branch above the top layer; checks out the new layer.", AllIcons.Vcs.Branch, { !service.state.busy && !rebasePaused() }) { service.state.stack?.let(actions::add) }
        action("Push stack", "Push the stack, create missing PRs, and choose which PRs are ready for review.", AllIcons.Actions.Upload, ::canOperate) { service.state.stack?.let { actions.operation(it, "push") } }
        action("Sync stack…", "Fetch, rebase, push and synchronize the stack with GitHub. Check out a layer first.", AllIcons.Actions.Refresh, ::canOperate) { service.state.stack?.let { actions.operation(it, "sync") } }
        action("Rebase…", "Choose whole-stack, upstack, downstack or layer-only rebase. Partial rebases start at the selected layer.", ProStackedIcons.RebaseMenu, ::canOperate) { showRebase() }
        action("Unstack…", "Remove stack tracking, with optional PR closing and branch cleanup.", ProStackedIcons.Unstack, ::canOperate) { service.state.stack?.let(actions::unstack) }
        action("More stack actions", "Merge through a layer, or continue/abort a paused rebase.", AllIcons.Actions.MoreHorizontal) { showMore() }
        toolbar = ActionManager.getInstance().createActionToolbar("ProStacked.Stack", group, true).apply { targetComponent = this@StackOverviewPanel }
        notice.add(note, BorderLayout.NORTH); notice.add(rebaseLink)
        add(JPanel(BorderLayout()).apply {
            add(toolbar.component, BorderLayout.NORTH)
            add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(8))).apply {
                border = JBUI.Borders.empty(6, 10, 8, 10); add(heading); add(summary); add(progressRow); add(feedback); add(recovery); add(notice)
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
    private fun popup(title: String, entries: List<Triple<String, Boolean, () -> Unit>>) {
        val group = DefaultActionGroup()
        entries.forEach { (text, enabled, run) -> group.add(object : DumbAwareAction(text) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled }
            override fun actionPerformed(e: AnActionEvent) = run()
        }) }
        JBPopupFactory.getInstance().createActionGroupPopup(title, group, DataManager.getInstance().getDataContext(this),
            JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true).showUnderneathOf(toolbar.component)
    }
    private fun showRebase() {
        val stack = service.state.stack ?: return
        popup("Rebase stack", StackRebaseMode.entries.map { mode ->
            Triple(mode.label, canOperate() && (mode !in setOf(StackRebaseMode.UPSTACK, StackRebaseMode.DOWNSTACK) || selected() != null)) {
                actions.operation(stack, "rebase", mode, selected())
            }
        })
    }
    private fun showMore() {
        val stack = service.state.stack ?: return
        val legacy = WorkspaceActions(service)
        val layer = list.selectedValue?.details?.layer
        popup("Stack actions", listOf(
            Triple("Merge through selected layer…", canOperate() && layer?.pr != null) { layer?.pr?.let { legacy.mergeStack(stack, it) } },
            Triple("Continue rebase", !service.state.busy && rebasePaused()) { actions.operation(stack, "continue") },
            Triple("Abort rebase…", !service.state.busy && rebasePaused()) { actions.operation(stack, "abort") }))
    }
    private fun render(state: WorkspaceState) {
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
        val outcome = state.stackFeedback?.takeIf { it.repository == state.repository?.slug && it.stack?.let { original -> sameStack(original, stack) } == true }
        feedback.isVisible = outcome != null
        if (outcome != null) {
            feedbackTitle.text = if (service.demo) "Demo: ${outcome.title}" else outcome.title
            feedbackTitle.icon = when (outcome.kind) {
                StackFeedbackKind.INFORMATION -> AllIcons.General.Information
                StackFeedbackKind.WARNING -> AllIcons.General.Warning
                StackFeedbackKind.ERROR -> AllIcons.General.Error
            }
            feedbackBody.text = outcome.detail + if (service.demo) "\nNo Git or GitHub changes were made." else ""
            feedbackBody.caretPosition = 0
        }
        recovery.isVisible = rebasePaused()
        if (recovery.isVisible) recoveryMessage.text = "Stack rebase paused on ${details?.pausedBranch ?: state.branch}. Current checkout: ${state.branch}. Resolve and stage conflicts before continuing."
        continueRebase.isEnabled = !state.busy; abortRebase.isEnabled = !state.busy
        val firstBehind = details?.layers?.firstOrNull { it.needsRebase == true }
        notice.isVisible = firstBehind != null || details?.warning != null
        val parent = firstBehind?.let { val i = stack.layers.indexOfFirst { layer -> layer.branch == it.layer.branch }; if (i <= 0) stack.base else stack.layers[i - 1].branch }
        note.text = details?.warning ?: firstBehind?.let { "${it.layer.branch} is behind $parent." }
        note.toolTipText = details?.warning ?: "Compared with local branches and the last-fetched remote base. Refresh your Git refs for newer remote commits."
        rebaseLink.isVisible = firstBehind != null; rebaseLink.isEnabled = canOperate()
        updateLayerActions()
        toolbar.updateActionsImmediately()
    }
    override fun dispose() { unsubscribe() }
}
