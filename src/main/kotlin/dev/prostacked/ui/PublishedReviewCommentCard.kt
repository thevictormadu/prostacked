package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import javax.swing.*

internal typealias CommitSuggestionAction = (ReviewComment, String, String, Int) -> Unit
internal typealias PublishedCommentChange = (ReviewComment, String?, (Result<ReviewComment?>) -> Unit) -> Unit

internal class PublishedReviewCommentCard(
    private var comment: ReviewComment, private val anchor: LineAnchor?, private val original: String?, private val aiGenerated: Boolean,
    private var actions: List<JComponent>, editorBackground: () -> Color,
    private val account: String = "", private val change: PublishedCommentChange? = null,
) : ReviewCommentCard(editorBackground) {
    constructor(comment: ReviewComment, anchor: LineAnchor?, original: String?, aiGenerated: Boolean,
                actions: List<JComponent>, editorBackground: () -> Color) :
        this(comment, anchor, original, aiGenerated, actions, editorBackground, "", null)

    internal var commitSuggestion: CommitSuggestionAction? = null
    /** Replies share their thread's location, so only the first comment repeats it. */
    internal var showLocation = true
    private var committing: SuggestionKey? = null
    private var editing = false
    internal var confirmation: CommentConfirmation = ::showCommentConfirmation
    private var waiting = false
    private var active = true
    private var error: String? = null
    private var removed = false
    private val editor = CommentTextArea(editablePublishedBody(comment.body), 5) { revalidate(); resized() }.apply {
        font = JBUI.Fonts.label()
        border = JBUI.Borders.empty(10, 12)
        accessibleContext.accessibleName = "Edit published comment"
    }
    var resized: () -> Unit = {}
    init { render() }
    fun updateActions(value: List<JComponent>, enabled: Boolean, suggestion: SuggestionKey? = null) {
        committing = suggestion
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
        if (editing) links.add(object : JButton() {
            override fun getPreferredSize() = JBUI.size(24, 24)
            override fun getMinimumSize() = preferredSize
            override fun getMaximumSize() = preferredSize
        }.apply {
            isOpaque = false; isContentAreaFilled = false; isBorderPainted = false
            border = JBUI.Borders.empty(); margin = JBUI.emptyInsets()
            putClientProperty("JButton.paintShadow", false)
            icon = AllIcons.Actions.Close; rolloverIcon = AllIcons.Actions.CloseHovered; isRolloverEnabled = true
            toolTipText = "Cancel editing"; accessibleContext.accessibleName = toolTipText
            isEnabled = enabled
            addActionListener { editing = false; error = null; editor.text = editablePublishedBody(comment.body); render() }
        }) else if (change != null) {
            if (canEditPublished(comment, account)) links.add(ActionLink("Edit").apply { autoHideOnDisable = false;
                isEnabled = enabled; toolTipText = "Edit this published comment on GitHub"
                addActionListener { editor.text = editablePublishedBody(comment.body); editing = true; error = null; render(); editor.requestFocusInWindow() }
            })
            if (canDeletePublished(comment, account)) links.add(ActionLink("Delete").apply { autoHideOnDisable = false;
                isEnabled = enabled; toolTipText = "Delete this published comment from GitHub after confirmation"
                addActionListener {
                    confirmation(this, "Delete Comment", "Delete this published comment from GitHub? This cannot be undone. Your review decision and other comments stay unchanged.", "Delete") { submit(null) }
                }
            })
        }
        add(commentHeader(comment.author, null, aiGenerated || comment.isCopilotReview,
            listOf(timestamp(comment.createdAt), anchor?.takeIf { showLocation }?.let(::location).orEmpty()).filter(String::isNotBlank).joinToString(" · "), links,
            avatar = githubAvatar(comment.author, comment.avatarUrl), severity = comment.copilotSeverity.takeIf { comment.isCopilotReview }), BorderLayout.NORTH)
        if (editing) {
            editor.isEnabled = enabled
            add(editor)
        } else add(inlineCommentBody(comment.body, original, anchor))
        val footer = column().apply { isOpaque = false }
        val actionRow = JPanel(FilterWrapLayout(gap = ACTION_GAP, rowGap = JBUI.scale(4))).apply {
            isOpaque = false
            // FlowLayout also puts its gap before the first action; cancel it so the row lines up with the text.
            border = BorderFactory.createEmptyBorder(JBUI.scale(2), -ACTION_GAP, 0, 0)
        }
        val commit = commitSuggestion
        if (!editing && commit != null && original != null && anchor?.side == DiffSide.RIGHT) {
            val document = commentMarkdownDocument(comment.body)
            val suggestions = generateSequence(document.firstChild) { it.next }
                .filterIsInstance<org.commonmark.node.FencedCodeBlock>()
                .filter { it.info?.trim() == "suggestion" && it.closingFenceLength != null }.toList()
            suggestions.forEachIndexed { index, block ->
                val running = committing == SuggestionKey(comment.id, index)
                val label = when {
                    running -> "Committing…"
                    suggestions.size == 1 -> "Commit suggestion…"
                    else -> "Commit suggestion ${index + 1}…"
                }
                actionRow.add(button(label) { commit(comment, original, block.literal, index) }.onCommentCard().apply {
                    if (running) {
                        icon = com.intellij.ui.AnimatedIcon.Default.INSTANCE
                        disabledIcon = icon
                    }
                    isEnabled = enabled && !running && (block.literal.isEmpty() || block.literal.removeSuffix("\n") != original)
                })
            }
        }
        error?.let { footer.add(prose(it)) }
        if (editing) {
            footer.add(JBTextArea("Changes are saved to GitHub. Your review decision stays unchanged.").apply {
                isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
                font = JBUI.Fonts.smallFont()
                foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
                border = JBUI.Borders.empty(2, 2, 8, 2)
            })
            footer.add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply {
                isOpaque = false
                add(commentCardButton(if (waiting) "Saving…" else "Save changes", primary = true).apply {
                    isEnabled = enabled
                    addActionListener { submit(editor.text) }
                })
            })
        } else if (waiting) {
            footer.add(prose("Deleting comment from GitHub…"))
        } else {
            actions.forEach(actionRow::add)
            if (actionRow.componentCount > 0) footer.add(actionRow)
        }
        add(footer, BorderLayout.SOUTH)
        revalidate(); repaint(); resized()
    }
}
