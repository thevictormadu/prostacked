package dev.prostacked.ui

import com.intellij.ui.DocumentAdapter
import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Color
import javax.swing.*
import javax.swing.event.DocumentEvent

/** An interactive component embedded below its anchor, never an editor-dialog launcher. */
internal class InlineCommentCard(
    initial: ReviewDraft, private val code: () -> String?, fresh: Boolean,
    private val save: (ReviewDraft) -> Unit, private val remove: (ReviewDraft) -> Unit,
    private val publish: (ReviewDraft) -> String?, private val cancelNew: () -> Unit,
    private val editorBackground: () -> Color = { UIManager.getColor("EditorPane.background") ?: JBColor.PanelBackground },
) : JPanel(BorderLayout(0, JBUI.scale(8))) {
    var draft = initial; private set
    private var editing = fresh
    private var saved = !fresh
    private var active = true
    private var publishEnabled = true
    private var notice: String? = null
    private var renderedCode: String? = null
    private val editor = JBTextArea(initial.body, 3, 0).apply {
        lineWrap = true; wrapStyleWord = true; font = UIManager.getFont("Label.font").deriveFont(java.awt.Font.PLAIN)
        emptyText.text = initial.anchor?.let { "Comment on ${location(it)}…" } ?: "Write a reply…"
        border = JBUI.Borders.empty(4)
        isOpaque = false
        getAccessibleContext().accessibleName = emptyText.text
    }
    private var saveButton: JButton? = null
    var resized: () -> Unit = {}
    init {
        background = JBColor {
            val base = editorBackground()
            val dark = (base.red * 299 + base.green * 587 + base.blue * 114) < 128000
            val target = if (dark) 255 else 0
            fun lift(channel: Int) = (channel + (target - channel) * if (dark) 0.055 else 0.025).toInt()
            Color(lift(base.red), lift(base.green), lift(base.blue))
        }
        border = BorderFactory.createCompoundBorder(JBUI.Borders.customLine(JBColor.border()), JBUI.Borders.empty(10))
        editor.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                editor.rows = editor.text.lines().size.coerceIn(3, 10)
                saveButton?.isEnabled = active && editor.text.isNotBlank()
                revalidate(); resized()
            }
        })
        editor.inputMap.put(KeyStroke.getKeyStroke("meta ENTER"), "saveComment")
        editor.inputMap.put(KeyStroke.getKeyStroke("ctrl ENTER"), "saveComment")
        editor.actionMap.put("saveComment", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) { saveButton?.takeIf { it.isEnabled }?.doClick() } })
        render()
    }
    fun focusEditor() { SwingUtilities.invokeLater { editor.requestFocusInWindow() } }
    fun update(value: ReviewDraft, canEdit: Boolean, canPublish: Boolean) {
        val changed = draft != value || active != canEdit || publishEnabled != canPublish || renderedCode != code()
        draft = value; active = canEdit; publishEnabled = canPublish
        if (editing) {
            editor.isEditable = canEdit
            saveButton?.isEnabled = canEdit && editor.text.isNotBlank()
        } else if (changed) render()
    }
    private fun attempt(action: () -> Unit) {
        runCatching(action).onFailure { notice = it.message ?: "Could not update this comment."; render() }
    }
    private fun render() {
        removeAll(); saveButton = null
        if (editing) {
            add(JBScrollPane(editor).apply { border = JBUI.Borders.empty(); isOpaque = false; viewport.isOpaque = false })
            val primary = JButton(if (saved) "Save" else "Add comment").apply {
                putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, true)
                saveButton = this; isEnabled = active && editor.text.isNotBlank()
                addActionListener { attempt {
                    val updated = draft.edit(editor.text)
                    save(updated); draft = updated; saved = true; editing = false; notice = null; render()
                } }
            }
            val suggest = JButton("Suggest a change").apply {
                isEnabled = active && code() != null
                toolTipText = if (code() == null) "Suggestions require lines on the published right-hand side." else "Insert a suggestion block containing the selected code."
                addActionListener {
                    val selectedCode = code()
                    if (active && selectedCode != null) {
                        val prefix = if (editor.caretPosition > 0 && editor.text[editor.caretPosition - 1] != '\n') "\n" else ""
                        editor.insert(prefix + suggestionMarkdown(selectedCode) + "\n", editor.caretPosition)
                        editor.requestFocusInWindow()
                    }
                }
            }
            val controls = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                isOpaque = false
                add(JPanel().apply {
                    isOpaque = false
                    layout = BoxLayout(this, BoxLayout.X_AXIS)
                    add(primary); add(Box.createHorizontalStrut(JBUI.scale(8))); add(suggest)
                }, BorderLayout.WEST)
                add(JButton("Cancel").apply { addActionListener {
                        if (!saved) cancelNew() else { editing = false; editor.text = draft.body; render() }
                } }, BorderLayout.EAST)
            }
            add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                isOpaque = false
                border = BorderFactory.createCompoundBorder(JBUI.Borders.customLine(JBColor.border(), 1, 0, 0, 0), JBUI.Borders.emptyTop(10))
                add(controls, BorderLayout.NORTH)
                add(JBLabel(notice ?: "Saved comments stay Pending until you publish.").apply {
                    foreground = JBColor.GRAY
                    font = font.deriveFont((font.size2D - 2).coerceAtLeast(10f))
                }, BorderLayout.SOUTH)
            }, BorderLayout.SOUTH)
        } else {
            val header = JPanel(BorderLayout()).apply { isOpaque = false }
            val label = when (draft.state) {
                DraftState.PUBLISHING -> "Publishing…"
                DraftState.FAILED -> "Publish failed"
                DraftState.NEEDS_RECHECK -> "Recheck location"
                else -> "Pending"
            }
            header.add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(JBLabel("You"))
                add(JBLabel(label).apply { isOpaque = true; background = JBColor(0xFFF2CE, 0x514225); foreground = JBColor(0x725719, 0xE8C46D); border = JBUI.Borders.empty(1, 5) })
                draft.anchor?.let { add(JBLabel(location(it)).apply { foreground = JBColor.GRAY }) }
            })
            header.add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(ActionLink("Edit").apply { isEnabled = active; addActionListener { editing = true; editor.text = draft.body; render(); focusEditor() } })
                add(ActionLink("Delete").apply { isEnabled = active; addActionListener { confirm("Delete this unpublished comment?", "Delete") { remove(draft) } } })
                add(ActionLink("Publish").apply {
                    isEnabled = publishEnabled && draft.state !in setOf(DraftState.PUBLISHING, DraftState.NEEDS_RECHECK, DraftState.PUBLISHED)
                    toolTipText = "Publish only this comment to GitHub."
                    addActionListener { confirm("Publish this comment to ${draft.repo} #${draft.pr}?", "Publish comment") { notice = publish(draft); render() } }
                })
            }, BorderLayout.EAST)
            add(header, BorderLayout.NORTH)
            renderedCode = code()
            add(inlineCommentBody(draft.body, renderedCode, draft.anchor))
            (notice ?: draft.error)?.let { add(prose(it), BorderLayout.SOUTH) }
        }
        revalidate(); repaint(); resized()
    }
    private fun confirm(message: String, caption: String, action: () -> Unit) {
        (layout as BorderLayout).getLayoutComponent(BorderLayout.SOUTH)?.let(::remove)
        add(column(JBLabel(message), JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(JButton("Cancel").apply { addActionListener { render() } })
            add(JButton(caption).apply { addActionListener { attempt(action) } })
        }).apply { isOpaque = false }, BorderLayout.SOUTH)
        revalidate(); repaint(); resized()
    }
    companion object {
        private fun location(anchor: LineAnchor) = if (anchor.startLine == anchor.endLine) "line ${anchor.endLine}" else "lines ${anchor.startLine}–${anchor.endLine}"
    }
}
