package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.CreationCommit
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent

internal class CreationCommitPicker(commits: List<CreationCommit>, private val selectedSha: String?,
                                    private val choose: (CreationCommit?) -> Unit) : JPanel(BorderLayout()) {
    private val commits = commits.sortedByDescending {
        runCatching { java.time.OffsetDateTime.parse(it.authoredAt).toInstant() }.getOrDefault(java.time.Instant.MIN)
    }
    internal data class Choice(val commit: CreationCommit?)
    val search = SearchTextField(false).apply { textEditor.emptyText.text = "Search commits"; textEditor.accessibleContext.accessibleName = "Search commits" }
    private val model = DefaultListModel<Choice>()
    val list = JBList(model).apply {
        fixedCellWidth = 0
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = ListCellRenderer<Choice> { parent, choice, _, active, _ ->
            val commit = choice.commit
            JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                background = if (active) parent.selectionBackground else parent.background
                border = JBUI.Borders.empty(8, 10)
                add(JBLabel(if (commit?.sha == selectedSha) AllIcons.Actions.Checked else null).apply { preferredSize = JBUI.size(16, 20) }, BorderLayout.WEST)
                add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                    isOpaque = false
                    add(JBLabel(commit?.subject ?: "All commits (${commits.size})").apply {
                        putClientProperty("html.disable", true)
                        foreground = if (active) parent.selectionForeground else parent.foreground
                        toolTipText = commit?.subject
                    }, BorderLayout.NORTH)
                    if (commit != null) add(JBLabel("${commit.author} · ${ReviewCommentCard.timestamp(commit.authoredAt)} · ${commit.shortSha}").apply {
                        putClientProperty("html.disable", true)
                        foreground = if (active) parent.selectionForeground else UIUtil.getContextHelpForeground()
                        font = font.deriveFont(Font.PLAIN, font.size2D - 1)
                    })
                })
                // Renderer panels are not displayable components; lay out their nested labels explicitly.
                setSize(parent.width, preferredSize.height)
                doLayout()
                components.filterIsInstance<JPanel>().forEach { it.doLayout() }
            }
        }
    }
    init {
        preferredSize = JBUI.size(480, 330)
        add(JPanel(BorderLayout()).apply { border = JBUI.Borders.empty(8); add(search) }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER })
        search.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) = filter() })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (SwingUtilities.isLeftMouseButton(e) && index >= 0 && list.getCellBounds(index, index).contains(e.point)) choose(model[index].commit)
            }
        })
        for (component in listOf(list, search.textEditor)) {
            component.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "chooseCommit")
            component.actionMap.put("chooseCommit", object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) { list.selectedValue?.let { choose(it.commit) } }
            })
        }
        for ((key, delta) in listOf("DOWN" to 1, "UP" to -1)) {
            search.textEditor.inputMap.put(KeyStroke.getKeyStroke(key), key)
            search.textEditor.actionMap.put(key, object : AbstractAction() {
                override fun actionPerformed(e: java.awt.event.ActionEvent) {
                    list.selectedIndex = (list.selectedIndex + delta).coerceIn(0, model.size - 1)
                    list.ensureIndexIsVisible(list.selectedIndex)
                }
            })
        }
        filter()
    }
    private fun filter() {
        val query = search.text.trim()
        val matching = commits.filter { query.isBlank() || it.subject.contains(query, true) || it.sha.contains(query, true) || it.author.contains(query, true) }
        model.clear(); model.addElement(Choice(null)); matching.forEach { model.addElement(Choice(it)) }
        list.selectedIndex = if (query.isNotEmpty() && matching.isNotEmpty()) 1
            else matching.indexOfFirst { it.sha == selectedSha }.takeIf { it >= 0 }?.plus(1) ?: 0
    }
}

/** Keep the arrow next to the base; leave spare width after the head instead of between branches. */
internal class CreationBranchRow(private val base: JComponent, private val head: JComponent) : JPanel(null) {
    internal val arrow = JBLabel("←")
    init { isOpaque = false; add(base); add(arrow); add(head) }
    override fun getPreferredSize() = Dimension(base.preferredSize.width + head.preferredSize.width + arrow.preferredSize.width + JBUI.scale(16),
        maxOf(base.preferredSize.height, head.preferredSize.height, arrow.preferredSize.height, JBUI.scale(24)))
    override fun getMinimumSize() = JBUI.size(80, 24)
    override fun doLayout() {
        val gap = JBUI.scale(8)
        val arrowWidth = arrow.preferredSize.width
        val available = (width - arrowWidth - gap * 2).coerceAtLeast(0)
        val baseWidth = minOf(base.preferredSize.width, (available * 0.45).toInt())
        val headWidth = minOf(head.preferredSize.width, available - baseWidth)
        fun place(component: JComponent, x: Int, w: Int) {
            val h = minOf(height, component.preferredSize.height)
            component.setBounds(x, height / 2 - h / 2, w, h)
        }
        place(base, 0, baseWidth); place(arrow, baseWidth + gap, arrowWidth); place(head, baseWidth + gap * 2 + arrowWidth, headWidth)
    }
}
