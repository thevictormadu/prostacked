package dev.prostacked.ui

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*
import javax.swing.event.DocumentEvent

internal class StackUnstackPanel(private val repo: Repository, private val preview: StackRemovalPreview) : JPanel(BorderLayout(0, JBUI.scale(12))) {
    val github = JCheckBox("Remove the stack grouping on GitHub", true)
    val closePulls = JCheckBox("Close open pull requests (${preview.openPulls.size})")
    val deleteRemote = JCheckBox("Delete branches on ${repo.remote} (${preview.remoteHeads.size})")
    val deleteLocal = JCheckBox("Delete local branches (${preview.localHeads.size})")
    val comment = JBTextArea(2, 30).apply {
        lineWrap = true; wrapStyleWord = true; font = UIManager.getFont("Label.font")
        emptyText.text = "Optional closing comment, added to each PR"; accessibleContext.accessibleName = "Closing comment"
    }
    private val commentRow = JPanel(BorderLayout()).apply {
        isOpaque = false; border = JBUI.Borders.empty(4, 24, 6, 0); add(JBScrollPane(comment))
    }
    val checkoutNote = JBLabel().apply { foreground = UIUtil.getContextHelpForeground(); putClientProperty("html.disable", true) }
    val commands = JTextArea().apply {
        isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = false
        font = Font(Font.MONOSPACED, Font.PLAIN, 11); foreground = UIUtil.getContextHelpForeground()
    }
    val options get() = StackRemovalOptions(github.isSelected, closePulls.isSelected, comment.text, deleteRemote.isSelected, deleteLocal.isSelected)
    init {
        border = JBUI.Borders.empty(4); preferredSize = JBUI.size(510, 540)
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            isOpaque = false
            add(JBLabel(preview.stack.number?.let { "Stack #$it" } ?: "Local stack").apply { font = font.deriveFont(Font.BOLD) }, BorderLayout.NORTH)
            add(JBLabel("${preview.stack.layers.size} layers on ${preview.stack.base}").apply { foreground = UIUtil.getContextHelpForeground() })
        }, BorderLayout.NORTH)
        val body = JPanel(VerticalLayout(JBUI.scale(3))).apply { isOpaque = false }
        val layersBackground = JBColor.namedColor("ProStacked.StackLayers.background", JBColor(0xF2F3F5, 0x25272B))
        val layers = JBList(*preview.stack.layers.asReversed().map { it.branch + (it.pr?.let { n -> "  #$n" } ?: "") }.toTypedArray()).apply {
            background = layersBackground
            fixedCellHeight = JBUI.scale(24)
            border = JBUI.Borders.empty(6, 8)
            accessibleContext.accessibleName = "Stack layers"
        }
        body.add(JBScrollPane(layers).apply {
            background = layersBackground
            viewport.background = layersBackground
            preferredSize = JBUI.size(500, preview.stack.layers.size.coerceIn(1, 4) * 24 + 14)
            border = JBUI.Borders.customLine(JBColor.border())
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        })
        body.add(JBLabel("Tracking").apply { font = font.deriveFont(Font.BOLD); border = JBUI.Borders.emptyTop(6) })
        body.add(JCheckBox("Stop tracking this stack locally", true).apply { isEnabled = false; isOpaque = false })
        body.add(github)
        body.add(JBLabel("Pull requests").apply { font = font.deriveFont(Font.BOLD); border = JBUI.Borders.emptyTop(5) })
        body.add(closePulls); body.add(commentRow)
        body.add(JBLabel("Branches").apply { font = font.deriveFont(Font.BOLD); border = JBUI.Borders.emptyTop(5) })
        body.add(deleteRemote); body.add(deleteLocal)
        body.add(JBLabel("Local deletion also removes unmerged branches.").apply {
            foreground = UIUtil.getContextHelpForeground(); font = font.deriveFont(font.size2D - 1); border = JBUI.Borders.emptyLeft(24)
        })
        body.add(checkoutNote)
        add(JBScrollPane(body).apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER })
        add(JPanel(BorderLayout(0, JBUI.scale(5))).apply {
            isOpaque = false
            add(JBLabel("Commands").apply { foreground = UIUtil.getContextHelpForeground() }, BorderLayout.NORTH)
            add(JBScrollPane(commands).apply {
                border = JBUI.Borders.empty(); isOpaque = false; viewport.isOpaque = false
                preferredSize = JBUI.size(500, 85); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            })
        }, BorderLayout.SOUTH)
        listOf(github, closePulls, deleteRemote, deleteLocal).forEach { box ->
            box.isOpaque = false; box.cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            box.addActionListener { refresh() }
        }
        closePulls.isEnabled = preview.openPulls.isNotEmpty(); deleteRemote.isEnabled = preview.remoteHeads.isNotEmpty(); deleteLocal.isEnabled = preview.localHeads.isNotEmpty()
        comment.document.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) = refresh() })
        refresh()
    }
    private fun refresh() {
        commentRow.isVisible = closePulls.isSelected; comment.isEnabled = closePulls.isSelected
        checkoutNote.isVisible = deleteLocal.isSelected && preview.currentBranch in preview.localHeads
        checkoutNote.text = "Checks out ${preview.stack.base} before deleting the current branch."
        commands.text = stackRemovalCommands(repo, preview, options).joinToString("\n", transform = ::displayStackCommand)
        commands.caretPosition = 0; revalidate(); repaint()
    }
}
