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

internal class StackUnstackPanel(private val repo: Repository, private val preview: StackRemovalPreview, service: WorkspaceService? = null) : JPanel(BorderLayout(0, JBUI.scale(12))) {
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
    val commands = DialogCommandText()
    val options get() = StackRemovalOptions(github.isSelected, closePulls.isSelected, comment.text, deleteRemote.isSelected, deleteLocal.isSelected)
    init {
        border = JBUI.Borders.empty(4); preferredSize = JBUI.size(560, 620)
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            isOpaque = false
            add(JBLabel(preview.stack.number?.let { "Stack #$it" } ?: "Local stack").apply { font = font.deriveFont(Font.BOLD) }, BorderLayout.NORTH)
            add(JBLabel("${preview.stack.layers.size} layers on ${preview.stack.base}").apply { foreground = UIUtil.getContextHelpForeground() })
        }, BorderLayout.NORTH)
        val body = JPanel(VerticalLayout(JBUI.scale(3))).apply { isOpaque = false }
        body.add(OperationDialogPanel("Choose what to remove. Unselected branches and pull requests are kept.",
            stack = preview.stack, affected = preview.stack.layers.map { it.branch }, service = service))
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
            add(commandPreview(commands))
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
