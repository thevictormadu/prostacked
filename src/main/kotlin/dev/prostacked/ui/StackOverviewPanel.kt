package dev.prostacked.ui

import com.intellij.openapi.Disposable
import com.intellij.ui.components.*
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

internal class StackOverviewPanel(private val service: WorkspaceService) : JPanel(BorderLayout()), Disposable {
    private val actions = WorkspaceActions(service)
    private val title = JBLabel()
    private val center = JPanel(BorderLayout())
    private var shownStack: PrStack? = null
    private var shownBranch = ""
    private val unsubscribe: () -> Unit
    init {
        add(title, BorderLayout.NORTH); add(center)
        unsubscribe = service.listen { state ->
            val stack = state.stack
            if (stack != null && (shownStack != stack || shownBranch != state.branch)) {
                showStack(stack); shownStack = stack; shownBranch = state.branch
            }
        }
    }
    private fun showStack(stack: PrStack) {
        title.text = stack.toString()
        val list = JBList<StackLayer>(*stack.layers.toTypedArray()).apply {
            cellRenderer = object : DefaultListCellRenderer() {
                override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean): java.awt.Component {
                    val layer = value as StackLayer
                    return super.getListCellRendererComponent(list, "${index + 1}. ${if (layer.branch == service.state.branch) "● " else ""}${layer.branch}   ${layer.pr?.let { "#$it" } ?: "No PR"} · ${layer.state}", index, selected, focus)
                }
            }
        }
        list.addMouseListener(object : MouseAdapter() { override fun mouseClicked(e: MouseEvent) { if (e.clickCount == 2) list.selectedValue?.let(service::checkoutLayer) } })
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "checkout")
        list.actionMap.put("checkout", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) { list.selectedValue?.let(service::checkoutLayer) } })
        center.removeAll()
        center.add(column(prose("Trunk: ${stack.base}\nLayers are ordered from the trunk upward. Double-click a layer to check out only. Use Pull Requests for diff and comments."),
            row(button("Checkout selected") { list.selectedValue?.let(service::checkoutLayer) }, button("Rebase") { actions.stackOperation(stack, "rebase") },
                button("Push") { actions.stackOperation(stack, "push") }, button("Sync…") { actions.stackOperation(stack, "sync") },
                button("Continue rebase") { actions.stackOperation(stack, "continue") }, button("Abort rebase…") { actions.stackOperation(stack, "abort") }),
            row(button("Create/update PRs…") { actions.publishStack(stack) }, button("Merge through selected…") { list.selectedValue?.pr?.let { actions.mergeStack(stack, it) } })), BorderLayout.NORTH)
        center.add(JBScrollPane(list))
        center.revalidate(); center.repaint()
    }
    override fun dispose() { unsubscribe() }
}
