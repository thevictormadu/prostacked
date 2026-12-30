package dev.prostacked.ui

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.AnimatedIcon
import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Color
import javax.swing.*
import javax.swing.event.DocumentEvent

/** An interactive component embedded below its anchor, never an editor-dialog launcher. */
internal class InlineCommentCard(
    initial: ReviewDraft, private val code: () -> String?, fresh: Boolean,
    private val save: (ReviewDraft) -> Unit, private val remove: (ReviewDraft) -> Unit,
    private val publish: (ReviewDraft) -> String?, private val cancelNew: () -> Unit,
    editorBackground: () -> Color = { UIManager.getColor("EditorPane.background") ?: JBColor.PanelBackground },
) : ReviewCommentCard(editorBackground) {
    internal var confirmation: CommentConfirmation = ::showCommentConfirmation
    var draft = initial; private set
    private var editing = fresh
    private var saved = !fresh
    private var active = true
    private var publishEnabled = true
    private var notice: String? = null
    private var renderedCode: String? = null
    private val editor = JBTextArea(initial.body, 3, 0).apply {
        lineWrap = true; wrapStyleWord = true; font = JBFont.label()
        emptyText.text = when (initial.kind) {
            DraftKind.GENERAL -> "Write a comment on this pull request…"
            DraftKind.REPLY -> "Write a reply…"
            else -> "Leave a comment…"
        }
        border = JBUI.Borders.empty(4)
        isOpaque = false
        cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.TEXT_CURSOR)
        getAccessibleContext().accessibleName = emptyText.text
    }
    private var saveButton: JButton? = null
    var resized: () -> Unit = {}
    init {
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
        editor.inputMap.put(KeyStroke.getKeyStroke("ESCAPE"), "cancelComment")
        editor.actionMap.put("cancelComment", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) { cancelEditing() } })
        render()
    }
    private fun cancelEditing() {
        if (!saved) cancelNew() else { editing = false; editor.text = draft.body; render() }
    }
    fun focusCard() {
        isFocusable = true
        scrollRectToVisible(java.awt.Rectangle(0, 0, width, height))
        requestFocusInWindow()
    }
    fun focusEditor() { SwingUtilities.invokeLater { editor.requestFocusInWindow() } }
    val isEditing get() = editing
    /** Adds a quote without replacing anything already written, then leaves the caret below it. */
    fun quote(markdown: String) {
        if (!editing) return
        val (text, caret) = insertQuote(editor.text, editor.caretPosition, markdown)
        editor.text = text; editor.caretPosition = caret
        // Scroll the page as well as the editor once the card has its new height.
        SwingUtilities.invokeLater { scrollRectToVisible(java.awt.Rectangle(0, 0, width, height)); editor.requestFocusInWindow() }
    }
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
        setDraftEmphasis(draft)
        if (editing) {
            val close = com.intellij.ui.InplaceButton(com.intellij.openapi.ui.popup.IconButton("Cancel editing (Esc)",
                AllIcons.Actions.Close, AllIcons.Actions.CloseHovered)) { cancelEditing() }.apply {
                getAccessibleContext().accessibleName = "Cancel editing"
            }
            val title = when {
                saved -> "Edit comment"
                draft.kind == DraftKind.REPLY -> "Reply"
                draft.kind == DraftKind.GENERAL -> "Comment"
                else -> draft.anchor?.let { "Comment on ${ReviewCommentCard.location(it)}" + if (it.side == DiffSide.LEFT) " (base)" else "" } ?: "Comment"
            }
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(JBLabel(title).apply { font = JBFont.label().asBold() })
                    if (draft.aiGenerated) add(JBLabel("AI-generated").apply { foreground = AI_TEXT; font = JBFont.small() })
                })
                add(close, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(JBScrollPane(editor).apply { border = JBUI.Borders.empty(); isOpaque = false; viewport.isOpaque = false })
            val primary = commentCardButton(if (saved) "Save" else "Save draft", primary = true).apply {
                saveButton = this; isEnabled = active && editor.text.isNotBlank()
                toolTipText = "Saved comments stay Pending until you publish."
                addActionListener { attempt {
                    val updated = draft.edit(editor.text)
                    save(updated); draft = updated; saved = true; editing = false; notice = null; render()
                } }
            }
            val suggest = ActionLink("Suggest a change").apply {
                // Suggestions only apply to head-side code, so hide the link rather than show a dead control.
                isVisible = draft.kind != DraftKind.GENERAL && code() != null
                isEnabled = active
                toolTipText = "Insert a suggestion block containing the selected code."
                addActionListener {
                    val selectedCode = code()
                    if (active && selectedCode != null) {
                        val prefix = if (editor.caretPosition > 0 && editor.text[editor.caretPosition - 1] != '\n') "\n" else ""
                        editor.insert(prefix + suggestionMarkdown(selectedCode) + "\n", editor.caretPosition)
                        editor.requestFocusInWindow()
                    }
                }
            }
            val shortcut = if (com.intellij.openapi.util.SystemInfo.isMac) "⌘↩" else "Ctrl+Enter"
            add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                isOpaque = false
                border = BorderFactory.createCompoundBorder(JBUI.Borders.customLine(JBColor.border(), 1, 0, 0, 0), JBUI.Borders.emptyTop(8))
                add(JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                    isOpaque = false
                    add(suggest, BorderLayout.WEST)
                    add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, JBUI.scale(10), 0)).apply {
                        isOpaque = false
                        add(JBLabel("$shortcut Save · Esc Cancel").apply {
                            foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground(); font = JBFont.small()
                        })
                        add(primary)
                    }, BorderLayout.EAST)
                }, BorderLayout.NORTH)
                notice?.let { add(JBLabel(it).apply { foreground = ProStackedColors.failureForeground; font = JBFont.small() }, BorderLayout.SOUTH) }
            }, BorderLayout.SOUTH)
        } else {
            val label = when (draft.state) {
                DraftState.PUBLISHING -> "Publishing…"
                DraftState.PUBLISHED -> "Published"
                DraftState.FAILED -> "Publish failed"
                DraftState.NEEDS_RECHECK -> "Recheck location"
                else -> "Pending"
            }
            val actions = if (draft.state == DraftState.PUBLISHED) emptyList() else listOf(
                ActionLink("Edit").apply { autoHideOnDisable = false; isEnabled = active; addActionListener { editing = true; editor.text = draft.body; render(); focusEditor() } },
                ActionLink("Delete").apply { autoHideOnDisable = false; isEnabled = active; addActionListener { confirm(this, "This removes the unpublished comment from your local drafts.", "Delete") { remove(draft) } } },
                ActionLink(if (draft.state == DraftState.PUBLISHING) "Publishing…" else "Publish").apply { autoHideOnDisable = false;
                    if (draft.state == DraftState.PUBLISHING) {
                        icon = AnimatedIcon.Default()
                        disabledIcon = icon
                    }
                    isEnabled = publishEnabled && draft.state !in setOf(DraftState.PUBLISHING, DraftState.NEEDS_RECHECK, DraftState.PUBLISHED)
                    toolTipText = "Publish only this comment to GitHub."
                    addActionListener { confirm(this, "Only this comment will be published to ${draft.repo} #${draft.pr} on GitHub.", "Publish comment") {
                        notice = publish(draft)
                        if (notice == null) { draft = draft.copy(state = DraftState.PUBLISHING); active = false; publishEnabled = false }
                        render()
                    } }
                })
            val accent = when (draft.state) {
                DraftState.FAILED, DraftState.NEEDS_RECHECK -> ProStackedColors.failureForeground
                DraftState.PUBLISHED -> null
                else -> if (draft.aiGenerated) AI_ACCENT else HUMAN_DRAFT_ACCENT
            }
            add(commentHeader("You", label, draft.aiGenerated,
                draft.anchor?.let { ReviewCommentCard.location(it) + if (it.side == DiffSide.LEFT) " (base)" else "" },
                actions, statusAccent = accent), BorderLayout.NORTH)
            renderedCode = code()
            add(inlineCommentBody(draft.body, renderedCode, draft.anchor))
            (notice ?: draft.error)?.let { add(prose(it), BorderLayout.SOUTH) }
        }
        revalidate(); repaint(); resized()
    }
    /** Opens the saved draft for editing, e.g. from the Drafts list context menu. */
    fun startEditing() {
        if (editing || !active || draft.state in setOf(DraftState.PUBLISHING, DraftState.PUBLISHED)) { focusCard(); return }
        editing = true; editor.text = draft.body; render(); focusEditor()
    }
    private fun confirm(owner: JComponent, message: String, caption: String, action: () -> Unit) {
        val expected = draft
        confirmation(owner, if (caption == "Delete") "Delete Comment" else "Publish Comment", message, caption) {
            if (draft == expected && if (caption == "Delete") active else publishEnabled) attempt(action)
        }
    }
}
