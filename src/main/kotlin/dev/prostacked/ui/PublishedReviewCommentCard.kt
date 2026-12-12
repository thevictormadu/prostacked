package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import javax.swing.*

internal typealias PublishedCommentChange = (ReviewComment, String?, (Result<ReviewComment?>) -> Unit) -> Unit

internal class PublishedReviewCommentCard(
    private var comment: ReviewComment, private val anchor: LineAnchor?, private val original: String?, private val aiGenerated: Boolean,
    private var actions: List<JComponent>, editorBackground: () -> Color,
    private val account: String = "", private val change: PublishedCommentChange? = null,
) : ReviewCommentCard(editorBackground) {
    constructor(comment: ReviewComment, anchor: LineAnchor?, original: String?, aiGenerated: Boolean,
                actions: List<JComponent>, editorBackground: () -> Color) :
        this(comment, anchor, original, aiGenerated, actions, editorBackground, "", null)

    private var editing = false
    internal var confirmation: CommentConfirmation = ::showCommentConfirmation
    private var waiting = false
    private var active = true
    private var error: String? = null
    private var removed = false
    private val editor = JBTextArea(editablePublishedBody(comment.body), 5, 40).apply {
        lineWrap = true; wrapStyleWord = true
        accessibleContext.accessibleName = "Edit published comment"
    }
    var resized: () -> Unit = {}
    init { render() }
    fun updateActions(value: List<JComponent>, enabled: Boolean) {
        actions = value; active = enabled; render()
    }
    private fun submit(body: String?) {
        if (!active || waiting || change == null) return
        if (body != null && body.isBlank()) { error = "A comment cannot be empty."; render(); return }
        waiting = true; error = null; render()
        change.invoke(comment, body) { result ->
            waiting = false
            result.fold(onSuccess = { updated ->
                if (updated == null) removed = true else comment = updated
                editing = false
            }, onFailure = { error = it.message ?: "GitHub could not update this comment. Your edits are kept." })
            render()
        }
    }
    private fun render() {
        removeAll()
        if (removed) { isVisible = false; revalidate(); repaint(); resized(); return }
        val enabled = active && !waiting
        val links = mutableListOf<JComponent>()
        if (editing) links.add(commentCardButton("").apply {
            icon = com.intellij.util.IconUtil.scale(AllIcons.Actions.Close, null, 1.5f)
            toolTipText = "Cancel editing"; accessibleContext.accessibleName = toolTipText
            isEnabled = enabled
            addActionListener { editing = false; error = null; editor.text = editablePublishedBody(comment.body); render() }
        }) else if (change != null) {
            if (canEditPublished(comment, account)) links.add(ActionLink("Edit").apply {
                isEnabled = enabled; toolTipText = "Edit this published comment on GitHub"
                addActionListener { editor.text = editablePublishedBody(comment.body); editing = true; error = null; render(); editor.requestFocusInWindow() }
            })
            if (canDeletePublished(comment, account)) links.add(ActionLink("Delete").apply {
                isEnabled = enabled; toolTipText = "Delete this published comment from GitHub after confirmation"
                addActionListener {
                    confirmation(this, "Delete Comment", "Delete this published comment from GitHub? This cannot be undone. Your review decision and other comments stay unchanged.", "Delete") { submit(null) }
                }
            })
        }
        add(commentHeader(comment.author, "Published", aiGenerated || comment.isCopilotReview,
            listOf(timestamp(comment.createdAt), anchor?.let(::location).orEmpty()).filter(String::isNotBlank).joinToString(" · "), links,
            severity = comment.copilotSeverity.takeIf { comment.isCopilotReview }), BorderLayout.NORTH)
        if (editing) {
            editor.isEnabled = enabled
            add(JBScrollPane(editor).apply { border = JBUI.Borders.empty() })
        } else add(inlineCommentBody(comment.body, original, anchor))
        val footer = column().apply { isOpaque = false }
        error?.let { footer.add(prose(it)) }
        if (editing) {
            footer.add(prose("Save changes updates this comment on GitHub. Your submitted review decision stays unchanged."))
            footer.add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
                isOpaque = false
                add(commentCardButton(if (waiting) "Saving…" else "Save changes", primary = true).apply {
                    isEnabled = enabled
                    addActionListener { submit(editor.text) }
                })
            })
        } else if (waiting) {
            footer.add(prose("Deleting comment from GitHub…"))
        } else if (actions.isNotEmpty()) footer.add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(10), 0)).apply {
            isOpaque = false; actions.forEach(::add)
        })
        add(footer, BorderLayout.SOUTH)
        revalidate(); repaint(); resized()
    }
}
