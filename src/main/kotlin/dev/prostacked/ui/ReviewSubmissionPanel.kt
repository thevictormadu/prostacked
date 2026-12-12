package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal data class ReviewSubmissionChoice(val ids: Set<String>, val summary: String, val event: String)
internal fun reviewIncludedByDefault(draft: ReviewDraft) = draft.state !in setOf(DraftState.PUBLISHED, DraftState.NEEDS_RECHECK) &&
    (!draft.aiGenerated || draft.state != DraftState.DRAFT)
internal fun reviewExcerpt(body: String): String = body.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
    .replace(Regex("\\s+"), " ").trim().let { if (it.length > 155) it.take(152) + "…" else it }

/** A compact, nonmodal review preview. Checking an AI draft explicitly includes it in submission. */
internal class ReviewSubmissionPanel(
    drafts: List<ReviewDraft>,
    initial: ReviewSubmissionChoice,
    ownPr: Boolean,
    private val navigate: (ReviewDraft) -> Unit,
    private val remember: (ReviewSubmissionChoice) -> Unit,
    private val submit: (ReviewSubmissionChoice) -> String?,
    close: () -> Unit,
    private val deleteDraft: ((ReviewDraft) -> String?)? = null,
) : JPanel(BorderLayout(0, JBUI.scale(10))) {
    private val pendingDrafts = drafts.toMutableList()
    internal var confirmation: CommentConfirmation = ::showCommentConfirmation
    private val selected = initial.ids.filterTo(mutableSetOf()) { id -> pendingDrafts.any { it.id == id && it.state != DraftState.NEEDS_RECHECK } }
    val summary = JBTextArea(initial.summary, 3, 30).apply {
        lineWrap = true; wrapStyleWord = true
        emptyText.text = "Review summary (optional)"
        accessibleContext.accessibleName = "Review summary"
    }
    val submitButton = JButton("Submit review").apply {
        putClientProperty(com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.DEFAULT_STYLE_KEY, true)
        isOpaque = false; cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }
    private val error = JBTextArea().apply {
        isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
        foreground = JBColor.RED; isVisible = false; font = JBUI.Fonts.smallFont()
    }
    private var event = initial.event
    private val existingSummary = pendingDrafts.firstOrNull { it.kind == DraftKind.REVIEW }
    private fun choice() = ReviewSubmissionChoice(selected.toSet(), summary.text, event)
    private fun changed() {
        remember(choice())
        val count = pendingDrafts.count { it.id in selected && it.kind != DraftKind.REVIEW }
        submitButton.text = if (count == 0) "Submit review" else "Submit review · $count"
        submitButton.isEnabled = selected.isNotEmpty() || summary.text.isNotBlank() || event != "COMMENT"
        error.isVisible = false
    }
    init {
        border = JBUI.Borders.empty(12)
        preferredSize = JBUI.size(420, 280 + pendingDrafts.count { it.kind != DraftKind.REVIEW }.coerceIn(0, 3) * 100)
        add(JPanel(BorderLayout()).apply {
            isOpaque = false
            add(JBLabel("Submit review").apply { font = font.deriveFont(java.awt.Font.BOLD, font.size2D + 1) })
            add(JButton(com.intellij.icons.AllIcons.Actions.Close).apply {
                isBorderPainted = false; isContentAreaFilled = false
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                toolTipText = "Close review preview"; accessibleContext.accessibleName = toolTipText
                addActionListener { close() }
            }, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        val cards = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS); isOpaque = false }
        val empty = JBLabel("No pending comments. You can still submit a review.").apply {
            isVisible = pendingDrafts.none { it.kind != DraftKind.REVIEW }
        }
        pendingDrafts.filter { it.kind != DraftKind.REVIEW }.forEach { draft ->
            val gap = Box.createVerticalStrut(JBUI.scale(8))
            val card = object : ReviewCommentCard({ UIManager.getColor("Panel.background") ?: JBColor.PanelBackground }) {
                init { setAiEmphasis(draft.aiGenerated) }
            }.apply {
                layout = BorderLayout(JBUI.scale(6), JBUI.scale(4))
                alignmentX = LEFT_ALIGNMENT; maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(132))
            }
            val include = JCheckBox().apply {
                isOpaque = false
                isSelected = draft.id in selected
                isEnabled = draft.state != DraftState.NEEDS_RECHECK
                toolTipText = if (draft.state == DraftState.NEEDS_RECHECK) "Recheck this draft's location before submitting it, or use Delete to remove it"
                    else if (draft.aiGenerated && draft.state == DraftState.DRAFT) "Include this AI draft in your review" else "Include this comment"
                accessibleContext.accessibleName = "$toolTipText: ${reviewExcerpt(draft.body)}"
                addActionListener { if (isSelected) selected.add(draft.id) else selected.remove(draft.id); changed() }
            }
            val location = draft.anchor?.let { "${it.path}:${it.startLine}${if (it.endLine != it.startLine) "–${it.endLine}" else ""}" }
                ?: if (draft.kind == DraftKind.REPLY) "Review conversation" else "PR discussion"
            val excerpt = JBTextArea(reviewExcerpt(draft.body)).apply {
                isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
                rows = ((text.length + 41) / 42).coerceIn(1, 4)
                font = JBUI.Fonts.label().deriveFont(java.awt.Font.PLAIN); border = JBUI.Borders.empty(2, 0)
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                addMouseListener(object : java.awt.event.MouseAdapter() {
                    override fun mouseClicked(e: java.awt.event.MouseEvent) { if (SwingUtilities.isLeftMouseButton(e)) navigate(draft) }
                })
            }
            val content = JPanel(BorderLayout(0, JBUI.scale(3))).apply {
                isOpaque = false
                add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                    isOpaque = false
                    add(ActionLink(location).apply {
                        toolTipText = "Open this comment to review or edit it"
                        addActionListener { navigate(draft) }
                    })
                    if (deleteDraft != null && draft.state !in setOf(DraftState.PUBLISHING, DraftState.PUBLISHED)) {
                        add(ActionLink("Delete").apply {
                            autoHideOnDisable = false
                            toolTipText = "Delete this unpublished draft"
                            accessibleContext.accessibleName = "Delete draft: $location"
                            addActionListener {
                                confirmation(this, "Delete Draft", "Delete this unpublished comment from your local drafts? Published comments on GitHub will not be affected.", "Delete") {
                                    if (pendingDrafts.any { it.id == draft.id }) {
                                        val problem = runCatching { deleteDraft.invoke(draft) }
                                            .getOrElse { it.message ?: "Could not delete this draft. Try again." }
                                        if (problem == null) {
                                            pendingDrafts.removeAll { it.id == draft.id }
                                            selected.remove(draft.id)
                                            cards.remove(card); cards.remove(gap)
                                            empty.isVisible = pendingDrafts.none { it.kind != DraftKind.REVIEW }
                                            changed()
                                            cards.revalidate(); cards.repaint()
                                        } else { error.text = problem; error.isVisible = true }
                                        revalidate(); repaint()
                                    }
                                }
                            }
                        }, BorderLayout.EAST)
                    }
                }, BorderLayout.NORTH)
                add(excerpt)
                if (draft.state == DraftState.NEEDS_RECHECK || draft.aiGenerated || draft.kind in setOf(DraftKind.GENERAL, DraftKind.REPLY)) add(JBLabel(
                    if (draft.state == DraftState.NEEDS_RECHECK) "Needs recheck · open to relocate, or Delete to discard"
                    else if (draft.aiGenerated && draft.state == DraftState.DRAFT) "AI draft · include after reviewing"
                    else if (draft.aiGenerated) "AI comment" else "Published separately from the review"
                ).apply { font = JBUI.Fonts.smallFont(); foreground = if (draft.aiGenerated) AiReviewStyle.purple else JBColor.GRAY }, BorderLayout.SOUTH)
            }
            card.add(include, BorderLayout.WEST); card.add(content)
            cards.add(card)
            cards.add(gap)
        }
        cards.add(empty)
        cards.add(Box.createVerticalGlue())
        add(JBScrollPane(cards).apply {
            border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBar.unitIncrement = JBUI.scale(18)
        })
        val footer = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS); isOpaque = false }
        footer.add(JBLabel("Summary").apply { alignmentX = LEFT_ALIGNMENT })
        footer.add(Box.createVerticalStrut(JBUI.scale(4)))
        footer.add(JBScrollPane(summary).apply { alignmentX = LEFT_ALIGNMENT; maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(82)) })
        val choices = JPanel(FlowLayout(FlowLayout.LEFT, 0, JBUI.scale(5))).apply { alignmentX = LEFT_ALIGNMENT; isOpaque = false }
        val group = ButtonGroup()
        listOf("COMMENT" to "Comment", "APPROVE" to "Approve", "REQUEST_CHANGES" to "Request changes").forEach { (value, label) ->
            choices.add(JRadioButton(label).apply {
                group.add(this); isSelected = event == value
                isEnabled = existingSummary == null && (!ownPr || value == "COMMENT")
                toolTipText = if (ownPr && value != "COMMENT") "You cannot approve or request changes on your own PR" else when(value) {
                    "APPROVE" -> "Approve this pull request"
                    "REQUEST_CHANGES" -> "Ask the author to address your feedback"
                    else -> "Leave feedback without approving or requesting changes"
                }
                addActionListener { event = value; changed() }
            })
        }
        summary.isEditable = existingSummary == null
        footer.add(choices)
        footer.add(error.apply { alignmentX = LEFT_ALIGNMENT })
        footer.add(JPanel(BorderLayout()).apply {
            isOpaque = false; alignmentX = LEFT_ALIGNMENT
            add(JBLabel("Only selected comments will be published.").apply { font = JBUI.Fonts.smallFont(); foreground = JBColor.GRAY }, BorderLayout.NORTH)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, JBUI.scale(6))).apply { isOpaque = false; add(submitButton) })
        })
        add(footer, BorderLayout.SOUTH)
        summary.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = changed()
            override fun removeUpdate(e: DocumentEvent) = changed()
            override fun changedUpdate(e: DocumentEvent) = changed()
        })
        submitButton.addActionListener {
            val problem = if (event == "REQUEST_CHANGES" && summary.text.isBlank()) "Add a summary explaining the requested changes." else submit(choice())
            if (problem != null) { error.text = problem; error.isVisible = true; revalidate() }
        }
        changed()
    }
}
