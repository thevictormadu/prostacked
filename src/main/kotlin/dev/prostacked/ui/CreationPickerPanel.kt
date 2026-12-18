package dev.prostacked.ui

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.CreationOption
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent

internal fun CreationOption.selectionKey() = "${if (team) "team" else "item"}:$id"

/** Checkbox selections survive searching; single-choice branch pickers close immediately. */
internal class CreationPickerPanel(options: List<CreationOption>, selected: Set<String>, private val multiple: Boolean,
                                   private val changed: (Set<String>) -> Unit, private val close: () -> Unit) : JPanel(BorderLayout()) {
    val search = SearchTextField(false).apply { textEditor.emptyText.text = "Search…" }
    private val values = options
    private val chosen = selected.toMutableSet()
    private val model = DefaultListModel<CreationOption>()
    val list = JBList(model).apply {
        fixedCellHeight = JBUI.scale(32); selectionMode = ListSelectionModel.SINGLE_SELECTION
        emptyText.text = "No matching options"
        cellRenderer = ListCellRenderer<CreationOption> { parent, option, _, active, _ ->
            JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                background = if (active) parent.selectionBackground else parent.background
                border = JBUI.Borders.empty(4, 10)
                if (multiple) add(JCheckBox().apply {
                    isSelected = option.selectionKey() in chosen; isOpaque = false; isFocusable = false
                }, BorderLayout.WEST)
                add(JBLabel(option.label).apply {
                    putClientProperty("html.disable", true)
                    if (option.person || option.team) { icon = personIcon(option.id, option.avatarUrl, option.team, parent); iconTextGap = JBUI.scale(6) }
                    foreground = if (active) parent.selectionForeground else parent.foreground
                })
                option.color?.let { hex -> runCatching { Color.decode("#$hex") }.getOrNull() }?.let { color ->
                    add(JPanel().apply { background = color; preferredSize = JBUI.size(12, 12) }, BorderLayout.EAST)
                }
                toolTipText = option.description.ifBlank { null }
            }
        }
    }
    private val count = JBLabel()
    init {
        preferredSize = JBUI.size(320, 320)
        add(JPanel(BorderLayout()).apply { border = JBUI.Borders.empty(8); add(search) }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { border = JBUI.Borders.empty() })
        if (multiple) add(JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8); add(count)
            add(JButton("Done").apply { addActionListener { close() } }, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
        search.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) = filter() })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (SwingUtilities.isLeftMouseButton(e) && index >= 0 && list.getCellBounds(index, index).contains(e.point)) toggle(index)
            }
        })
        // Like platform list popups, the highlighted row follows the mouse.
        list.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (index >= 0 && list.getCellBounds(index, index).contains(e.point) && index != list.selectedIndex) list.selectedIndex = index
            }
        })
        for (component in listOf(list, search.textEditor)) {
            component.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "choose")
            component.actionMap.put("choose", object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) { if (list.selectedIndex >= 0) toggle(list.selectedIndex) }
            })
        }
        list.inputMap.put(KeyStroke.getKeyStroke("SPACE"), "choose")
        for ((key, delta) in listOf("DOWN" to 1, "UP" to -1)) {
            search.textEditor.inputMap.put(KeyStroke.getKeyStroke(key), key)
            search.textEditor.actionMap.put(key, object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) {
                    if (!model.isEmpty) { list.selectedIndex = (list.selectedIndex + delta).coerceIn(0, model.size - 1); list.ensureIndexIsVisible(list.selectedIndex) }
                }
            })
        }
        filter()
    }
    internal fun toggle(index: Int) {
        val option = model[index]
        if (!multiple) chosen.clear()
        if (!chosen.add(option.selectionKey())) chosen.remove(option.selectionKey())
        changed(chosen.toSet()); count.text = "${chosen.size} selected"; list.repaint()
        if (!multiple) close()
    }
    private fun filter() {
        val query = search.text.trim().removePrefix("@")
        model.clear()
        values.filter { query.isEmpty() || it.label.contains(query, true) || it.id.contains(query, true) || it.description.contains(query, true) }.forEach(model::addElement)
        if (!model.isEmpty) list.selectedIndex = 0
        count.text = "${chosen.size} selected"
    }
}
