package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Component
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent

internal fun filterReviewers(options: List<ReviewerOption>, owner: String, query: String): List<ReviewerOption> {
    val term = query.trim().removePrefix("@")
    return options.filter { term.isEmpty() || it.login.contains(term, true) || it.name.contains(term, true) || it.label(owner).contains(term, true) }
}

/** A single searchable list; selecting a row requests review and dismisses the flyout. */
internal class ReviewerPickerPanel(private val owner: String, private val choose: (ReviewerOption) -> Unit,
                                   retry: () -> Unit) : JPanel(BorderLayout()) {
    val search = SearchTextField(false).apply {
        textEditor.emptyText.text = "Search users and teams…"
        textEditor.accessibleContext.accessibleName = "Search reviewers"
    }
    private val model = DefaultListModel<ReviewerOption>()
    val list = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        fixedCellHeight = JBUI.scale(32)
        emptyText.text = "Loading reviewers…"
        cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(l: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean): Component {
                val option = value as ReviewerOption
                return super.getListCellRendererComponent(l, option.label(owner) + if (option.requested) " · Requested" else "", index, selected, focus).apply {
                    border = JBUI.Borders.empty(4, 10)
                    icon = if (option.requested) AllIcons.Actions.Checked else if (option.team) AllIcons.Nodes.ModuleGroup else AllIcons.General.User
                    isEnabled = !option.requested
                    toolTipText = option.name.ifBlank { option.label(owner) }
                }
            }
        }
    }
    private val status = JBLabel("Loading reviewers…", AnimatedIcon.Default.INSTANCE, SwingConstants.LEADING)
    private val retryLink = ActionLink("Retry").apply { isVisible = false; addActionListener { retry() } }
    private var options = emptyList<ReviewerOption>()
    private var isLoading = true

    init {
        preferredSize = JBUI.size(350, 330)
        add(JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(8)
            add(search)
        }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { border = JBUI.Borders.empty() })
        add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            border = JBUI.Borders.empty(8)
            add(status); add(retryLink, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) { filter() }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val index = list.locationToIndex(e.point)
                if (index >= 0 && list.getCellBounds(index, index).contains(e.point)) select()
            }
        })
        for (component in listOf(search.textEditor, list)) {
            component.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "requestReviewer")
            component.actionMap.put("requestReviewer", object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) = select()
            })
        }
        for ((key, direction) in listOf("DOWN" to 1, "UP" to -1)) {
            search.textEditor.inputMap.put(KeyStroke.getKeyStroke(key), "reviewer$key")
            search.textEditor.actionMap.put("reviewer$key", object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) {
                    if (model.isEmpty) return
                    list.selectedIndex = (list.selectedIndex + direction).coerceIn(0, model.size() - 1)
                    list.ensureIndexIsVisible(list.selectedIndex)
                }
            })
        }
    }
    private fun select() { list.selectedValue?.takeUnless { it.requested }?.let(choose) }
    private fun filter() {
        model.clear(); filterReviewers(options, owner, search.text).forEach(model::addElement)
        if (!model.isEmpty) list.selectedIndex = 0
        list.emptyText.text = if (isLoading) "Loading reviewers…" else if (options.isEmpty()) "No reviewers available" else "No matching users or teams"
    }
    fun loading() {
        isLoading = true
        options = emptyList(); model.clear(); list.emptyText.text = "Loading reviewers…"
        status.text = "Loading reviewers…"; status.icon = AnimatedIcon.Default.INSTANCE; retryLink.isVisible = false
    }
    fun refreshing() {
        status.text = "Refreshing reviewers…"; status.icon = AnimatedIcon.Default.INSTANCE
    }
    fun loaded(result: Result<ReviewerDirectory>) {
        isLoading = false
        val directory = result.getOrNull()
        if (directory != null && (directory.warnings.isEmpty() || options.isEmpty())) options = directory.reviewers
        filter()
        val warning = result.exceptionOrNull()?.message ?: directory?.warnings?.joinToString(" ").orEmpty()
        status.icon = if (warning.isNotBlank()) AllIcons.General.Warning else null
        status.text = when {
            warning.isNotBlank() -> "Some reviewers could not be loaded"
            options.isEmpty() -> "No eligible users or teams"
            else -> "Select a reviewer to send a request"
        }
        status.toolTipText = warning.ifBlank { null }
        retryLink.text = if (warning.isNotBlank()) "Retry" else "Refresh"
        retryLink.isVisible = true
    }
}
