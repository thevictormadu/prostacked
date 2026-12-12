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
    private val rebaseLink = ActionLink("Rebase whole stack").apply {
        autoHideOnDisable = false
        addActionListener { service.state.stack?.let { actions.operation(it, "rebase") } }
    }
    private val toolbar: ActionToolbar
    private val unsubscribe: () -> Unit
    private fun selected() = list.selectedValue?.takeUnless { it.base }?.branch
    private fun canOperate() = !service.state.busy && !service.state.offline && service.state.stack?.layers?.any { it.branch == service.state.branch } == true
    init {
        val group = DefaultActionGroup()
        fun action(text: String, description: String, icon: Icon, enabled: () -> Boolean = { !service.state.busy }, run: (AnActionEvent) -> Unit) {
            group.add(object : DumbAwareAction(text, description, icon), TooltipDescriptionProvider {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled(); e.presentation.description = description }
                override fun actionPerformed(e: AnActionEvent) = run(e)
            })
        }
        action("Back to stacks", "Return to the stack list.", AllIcons.Actions.Back, { true }) { service.backToStacks() }
        group.addSeparator()
        action("Add layer", "Choose or create a branch above the top layer; checks out the new layer.", AllIcons.Vcs.Branch) { service.state.stack?.let(actions::add) }
        action("Push stack", "Push every active layer. Check out a layer of this stack first.", AllIcons.Actions.Upload, ::canOperate) { service.state.stack?.let { actions.operation(it, "push") } }
        action("Sync stack", "Fetch, rebase, push and synchronize the stack with GitHub. Check out a layer first.", AllIcons.Actions.Refresh, ::canOperate) { service.state.stack?.let { actions.operation(it, "sync") } }
        action("Rebase…", "Choose whole-stack, upstack, downstack or layer-only rebase. Partial rebases start at the selected layer.", AllIcons.Vcs.Merge, ::canOperate) { showRebase() }
        action("Unstack…", "Remove stack tracking or grouping while retaining branches and PRs.", ProStackedIcons.Unstack, ::canOperate) { showUnstack() }
        action("More stack actions", "Create PRs, merge through a layer, or continue/abort a paused rebase.", AllIcons.Actions.MoreHorizontal) { showMore() }
        toolbar = ActionManager.getInstance().createActionToolbar("ProStacked.Stack", group, true).apply { targetComponent = this@StackOverviewPanel }
        notice.add(note, BorderLayout.NORTH); notice.add(rebaseLink)
        add(JPanel(BorderLayout()).apply {
            add(toolbar.component, BorderLayout.NORTH)
            add(JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(8))).apply {
                border = JBUI.Borders.empty(6, 10, 8, 10); add(heading); add(summary); add(progressRow); add(notice)
            })
        }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { border = JBUI.Borders.empty() })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && index >= 0 && list.getCellBounds(index, index).contains(e.point)) checkout()
            }
        })
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "checkout")
        list.actionMap.put("checkout", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) = checkout() })
        list.addListSelectionListener { toolbar.updateActionsImmediately() }
        unsubscribe = service.listen(::render)
    }
    private fun checkout() {
        if (service.state.busy) return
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
    private fun showUnstack() {
        val stack = service.state.stack ?: return
        popup("Unstack", listOf(Triple("Unstack locally and on GitHub…", canOperate()) { actions.operation(stack, "unstack") },
            Triple("Remove local tracking only…", canOperate()) { actions.operation(stack, "unstack-local") }))
    }
    private fun showMore() {
        val stack = service.state.stack ?: return
        val legacy = WorkspaceActions(service)
        val layer = list.selectedValue?.details?.layer
        popup("Stack actions", listOf(
            Triple("Create/update pull requests…", canOperate()) { legacy.publishStack(stack) },
            Triple("Merge through selected layer…", canOperate() && layer?.pr != null) { layer?.pr?.let { legacy.mergeStack(stack, it) } },
            Triple("Continue rebase", !service.state.busy && service.state.stackDetails?.rebaseInProgress == true) { actions.operation(stack, "continue") },
            Triple("Abort rebase…", !service.state.busy && service.state.stackDetails?.rebaseInProgress == true) { actions.operation(stack, "abort") }))
    }
    private fun render(state: WorkspaceState) {
        val stack = state.stack ?: return
        val details = state.stackDetails?.takeIf { it.stack == stack }
        val rows = stackDisplayRows(stack, details, state.branch)
        if (listModel.elements().toList() != rows) {
            val selection = list.selectedValue?.branch ?: state.branch
            listModel.clear(); rows.forEach(listModel::addElement)
            rows.firstOrNull { it.branch == selection }?.let { list.setSelectedValue(it, false) }
        }
        val drafts = details?.layers?.count { it.draft == true }
        heading.text = stack.number?.let { "#$it" } ?: "Local stack"
        summary.text = "${stack.layers.size} layers on ${stack.base}" + (drafts?.let { " · $it drafts" } ?: "")
        summary.foreground = JBColor.GRAY
        progressRow.isVisible = state.busy || state.stackDetailsError != null
        cancel.isVisible = state.busy
        progress.text = state.stackDetailsError ?: state.message
        progress.icon = if (state.busy) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        val firstBehind = details?.layers?.firstOrNull { it.needsRebase == true }
        notice.isVisible = firstBehind != null || details?.warning != null
        val parent = firstBehind?.let { val i = stack.layers.indexOfFirst { layer -> layer.branch == it.layer.branch }; if (i <= 0) stack.base else stack.layers[i - 1].branch }
        note.text = if (firstBehind != null) "${firstBehind.layer.branch} is behind $parent." else details?.warning
        note.toolTipText = "Compared with local branches and the last-fetched remote base. Refresh your Git refs for newer remote commits."
        rebaseLink.isVisible = firstBehind != null; rebaseLink.isEnabled = canOperate()
        toolbar.updateActionsImmediately()
    }
    override fun dispose() { unsubscribe() }
}
