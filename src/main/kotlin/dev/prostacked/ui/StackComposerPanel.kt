package dev.prostacked.ui

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent

/** Branches are picked from the repository; a typed name adds an explicitly new branch to the plan. */
internal class StackComposerPanel(private val branches: List<String>, defaultBase: String,
                                  private val excluded: Set<String> = emptySet(), private val singleLayer: Boolean = false) : JPanel(BorderLayout(0, JBUI.scale(10))) {
    val base = JComboBox(branches.toTypedArray()).apply { selectedItem = defaultBase; isEnabled = !singleLayer }
    val search = SearchTextField(false).apply { textEditor.emptyText.text = "Search branches or type a new branch name" }
    private val availableModel = DefaultListModel<String>()
    val available = JBList(availableModel)
    private val layerModel = DefaultListModel<String>()
    val layers = JBList(layerModel)
    val error = JBLabel().apply { foreground = com.intellij.ui.JBColor.RED }
    val add = JButton("Add layer").apply { addActionListener { addChoice(available.selectedValue ?: search.text.trim()) } }
    val plan get() = layerModel.elements().toList()
    val baseBranch get() = base.selectedItem as? String ?: ""
    init {
        border = JBUI.Borders.empty(12); preferredSize = Dimension(620, 400)
        add(JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            add(JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
                add(JBLabel("Based on").apply { labelFor = base }, BorderLayout.WEST)
                add(base, BorderLayout.CENTER)
            }, BorderLayout.NORTH)
            add(search, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        val chosen = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JBLabel("Layers · bottom to top"), BorderLayout.NORTH)
            add(JBScrollPane(layers))
            add(JPanel(java.awt.GridLayout(1, 3, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(button("↑") { move(-1) }); add(button("↓") { move(1) })
                add(button("Remove") {
                    layers.selectedValuesList.forEach(layerModel::removeElement); refreshBranches()
                })
            }, BorderLayout.SOUTH)
        }
        // Equal columns with a theme-neutral gutter; no Swing split-pane handle or painted divider.
        add(JPanel(java.awt.GridLayout(1, 2, JBUI.scale(12), 0)).apply {
            isOpaque = false
            add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                add(JBLabel("Local branches"), BorderLayout.NORTH)
                add(JBScrollPane(available)); add(add, BorderLayout.SOUTH)
            })
            add(chosen)
        })
        add(column(error, JBLabel(if (singleLayer) "Adds a layer above the stack's top branch and checks it out."
            else "New names create branches. Creating the stack checks out its top layer.")), BorderLayout.SOUTH)
        available.selectionMode = ListSelectionModel.SINGLE_SELECTION
        available.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) { if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) available.selectedValue?.let(::addChoice) }
        })
        search.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) = refreshBranches() })
        search.textEditor.addActionListener { addChoice(available.selectedValue ?: search.text.trim()) }
        base.addActionListener { layerModel.removeElement(baseBranch); refreshBranches() }
        layers.cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(l: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean): java.awt.Component =
                super.getListCellRendererComponent(l, "${index + 1}. $value${if (value !in branches) "  (new)" else ""}", index, selected, focus)
        }
        refreshBranches()
    }
    fun addChoice(name: String) {
        val problem = when {
            name.isBlank() -> "Select a branch or enter a new name."
            name == baseBranch -> "The base cannot also be a layer."
            name in excluded -> "This branch already belongs to a stack."
            layerModel.contains(name) -> "That branch is already selected."
            singleLayer && !layerModel.isEmpty -> "Add one layer at a time."
            else -> null
        }
        error.text = problem.orEmpty()
        if (problem == null) { layerModel.addElement(name); search.text = ""; refreshBranches() }
    }
    fun validationError(): String? = if (baseBranch.isBlank()) "Select a base branch." else if (plan.isEmpty()) "Add at least one layer." else null
    private fun move(delta: Int) {
        val index = layers.selectedIndex
        if (index >= 0 && index + delta in 0 until layerModel.size()) {
            val value = layerModel.remove(index); layerModel.add(index + delta, value); layers.selectedIndex = index + delta
        }
    }
    private fun refreshBranches() {
        val selected = available.selectedValue
        availableModel.clear()
        branches.filter { it != baseBranch && it !in excluded && !layerModel.contains(it) && it.contains(search.text.trim(), true) }.forEach(availableModel::addElement)
        if (selected != null) available.setSelectedValue(selected, false)
        add.text = if (search.text.isNotBlank() && search.text.trim() !in branches && available.selectedValue == null) "Add new branch" else "Add layer"
    }
}
