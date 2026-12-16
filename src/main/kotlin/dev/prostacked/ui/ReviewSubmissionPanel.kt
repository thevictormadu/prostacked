package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.GridBagLayout
import java.awt.GridBagConstraints
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

internal data class ReviewSubmissionChoice(val ids: Set<String>, val summary: String, val event: String)
internal fun reviewIncludedByDefault(draft: ReviewDraft) = draft.state !in setOf(DraftState.PUBLISHED, DraftState.NEEDS_RECHECK) &&
    (!draft.aiGenerated || draft.state != DraftState.DRAFT)
internal fun draftDescription(draft: ReviewDraft): String = listOfNotNull(
    if (draft.aiGenerated) "AI draft" else "Your draft",
    when (draft.kind) {
        DraftKind.REPLY -> "Posts separately as a reply"
        DraftKind.GENERAL -> "Posts separately in PR discussion"
        else -> null
    }, when (draft.state) {
        DraftState.NEEDS_RECHECK -> "Needs recheck"
        DraftState.FAILED -> "Publication needs verification"
        DraftState.PUBLISHING -> "Awaiting publication receipt"
        else -> null
    }
).joinToString(" · ")

internal fun reviewExcerpt(body: String): String = body.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
    .replace(Regex("\\s+"), " ").trim().let { if (it.length > 155) it.take(152) + "…" else it }
internal fun reviewSummaryLocked(draft: ReviewDraft?) = draft != null && draft.state !in setOf(DraftState.DRAFT, DraftState.READY)
internal fun updatedReviewSummary(draft: ReviewDraft, choice: ReviewSubmissionChoice): ReviewDraft {
    require(draft.kind == DraftKind.REVIEW && !reviewSummaryLocked(draft))
    require(choice.summary.isNotBlank() || choice.event == "APPROVE")
    return draft.copy(body = choice.summary.ifBlank { "Approved." }, reviewEvent = choice.event).ready()
}

/** Subtle rounded preview surface; AI origin is a small label, not a frame around the card. */
private class ReviewPreviewCard : JPanel(BorderLayout(JBUI.scale(10), 0)) {
    init { isOpaque = false; border = JBUI.Borders.empty(12); alignmentX = LEFT_ALIGNMENT }
    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.color = JBColor.namedColor("ReviewPreview.background", JBColor(0xF5F6F8, 0x25272B))
            graphics.fillRoundRect(0, 0, width - 1, height - 1, JBUI.scale(12), JBUI.scale(12))
            graphics.color = JBColor.namedColor("ReviewPreview.border", JBColor(0xDFE1E5, 0x393B40))
            graphics.drawRoundRect(0, 0, width - 1, height - 1, JBUI.scale(12), JBUI.scale(12))
        } finally { graphics.dispose() }
        super.paintComponent(g)
    }
    override fun getMaximumSize() = Dimension(Int.MAX_VALUE, preferredSize.height)
    override fun getMinimumSize() = Dimension(0, preferredSize.height)
}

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
    private val summaryLocked = reviewSummaryLocked(existingSummary)
    private fun choice() = ReviewSubmissionChoice(selected.toSet(), summary.text, event)
    private fun changed() {
        remember(choice())
        val count = pendingDrafts.count { it.id in selected && it.kind != DraftKind.REVIEW }
        submitButton.text = if (count == 0) "Submit review" else "Submit review · $count"
        submitButton.isEnabled = selected.isNotEmpty() || summary.text.isNotBlank() || event != "COMMENT"
        error.isVisible = false
    }
    init {
        border = JBUI.Borders.empty(12, 14)
        minimumSize = JBUI.size(420, 330)
        add(JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.emptyBottom(4)
            add(JBLabel("Submit review").apply { font = font.deriveFont(java.awt.Font.BOLD, font.size2D + 1) })
            add(object : JButton(com.intellij.icons.AllIcons.Actions.Close) {
                override fun getPreferredSize() = JBUI.size(24, 24)
                override fun getMinimumSize() = preferredSize
                override fun getMaximumSize() = preferredSize
            }.apply {
                isBorderPainted = false; isContentAreaFilled = false
                isOpaque = false; border = JBUI.Borders.empty(); margin = JBUI.emptyInsets()
                cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                toolTipText = "Close review preview"; accessibleContext.accessibleName = toolTipText
                addActionListener { close() }
            }, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        val cards = object : JPanel(), Scrollable {
            init { layout = BoxLayout(this, BoxLayout.Y_AXIS); isOpaque = false; border = JBUI.Borders.emptyRight(8) }
            override fun getPreferredScrollableViewportSize() = preferredSize
            override fun getScrollableTracksViewportWidth() = true
            override fun getScrollableTracksViewportHeight() = false
            override fun getScrollableUnitIncrement(r: java.awt.Rectangle, orientation: Int, direction: Int) = JBUI.scale(18)
            override fun getScrollableBlockIncrement(r: java.awt.Rectangle, orientation: Int, direction: Int) = r.height
        }
        val empty = JBLabel("No pending comments. You can still submit a review.").apply {
            isVisible = pendingDrafts.none { it.kind != DraftKind.REVIEW }
        }
        pendingDrafts.filter { it.kind != DraftKind.REVIEW }.forEach { draft ->
            val gap = Box.createVerticalStrut(JBUI.scale(8))
            val card = ReviewPreviewCard()
            val include = JCheckBox().apply {
                isOpaque = false
                border = JBUI.Borders.empty(); margin = JBUI.emptyInsets()
                isSelected = draft.id in selected
                isEnabled = draft.state != DraftState.NEEDS_RECHECK
                toolTipText = if (draft.state == DraftState.NEEDS_RECHECK) "Recheck this draft's location before submitting it, or use Delete to remove it"
                    else if (draft.aiGenerated && draft.state == DraftState.DRAFT) "Include this AI draft in your review" else "Include this comment"
                accessibleContext.accessibleName = "$toolTipText: ${reviewExcerpt(draft.body)}"
                addActionListener { if (isSelected) selected.add(draft.id) else selected.remove(draft.id); changed() }
            }
            val location = draft.anchor?.let { "${it.path}:${it.startLine}${if (it.endLine != it.startLine) "–${it.endLine}" else ""}" }
                ?: if (draft.kind == DraftKind.REPLY) "Review conversation" else "PR discussion"
            val excerpt = inlineCommentBody(draft.body, null, draft.anchor).apply {
                accessibleContext.accessibleName = "Draft comment preview"
                toolTipText = "Use the file link above to open or edit this draft"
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
                add(object : JPanel(BorderLayout()) {
                    init { isOpaque = false; add(excerpt) }
                    override fun getPreferredSize(): Dimension {
                        val available = width.takeIf { it > 0 } ?: JBUI.scale(350)
                        val insets = excerpt.insets
                        val view = excerpt.ui.getRootView(excerpt)
                        view.setSize((available - insets.left - insets.right).coerceAtLeast(1).toFloat(), Float.MAX_VALUE)
                        return Dimension(available, kotlin.math.ceil(view.getPreferredSpan(javax.swing.text.View.Y_AXIS).toDouble()).toInt() + insets.top + insets.bottom)
                    }
                })
                add(JBLabel(draftDescription(draft)).apply {
                    font = JBUI.Fonts.smallFont(); foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
                    if (draft.aiGenerated) icon = AiReviewStyle.commentDot
                }, BorderLayout.SOUTH)
            }
            card.add(JPanel(BorderLayout()).apply { isOpaque = false; add(include, BorderLayout.NORTH) }, BorderLayout.WEST)
            card.add(content)
            cards.add(card)
            cards.add(gap)
        }
        cards.add(empty)
        add(JBScrollPane(cards).apply {
            border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBar.unitIncrement = JBUI.scale(18)
        })
        val footer = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS); isOpaque = false; border = JBUI.Borders.emptyTop(4) }
        footer.add(JBLabel("Summary").apply { alignmentX = LEFT_ALIGNMENT })
        footer.add(Box.createVerticalStrut(JBUI.scale(4)))
        summary.border = JBUI.Borders.empty(8)
        footer.add(JBScrollPane(summary).apply {
            alignmentX = LEFT_ALIGNMENT
            preferredSize = Dimension(0, JBUI.scale(84)); minimumSize = Dimension(0, JBUI.scale(84))
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(84))
        })
        footer.add(Box.createVerticalStrut(JBUI.scale(12)))
        val choices = JPanel(GridBagLayout()).apply { alignmentX = LEFT_ALIGNMENT; isOpaque = false }
        val group = ButtonGroup()
        listOf("COMMENT" to "Comment", "APPROVE" to "Approve", "REQUEST_CHANGES" to "Request changes").forEachIndexed { index, (value, label) ->
            choices.add(JRadioButton(label).apply {
                isOpaque = false; border = JBUI.Borders.empty(3, 0); margin = JBUI.emptyInsets()
                group.add(this); isSelected = event == value
                isEnabled = !summaryLocked && (!ownPr || value == "COMMENT")
                toolTipText = if (ownPr && value != "COMMENT") "You cannot approve or request changes on your own PR" else when(value) {
                    "APPROVE" -> "Approve this pull request"
                    "REQUEST_CHANGES" -> "Ask the author to address your feedback"
                    else -> "Leave feedback without approving or requesting changes"
                }
                addActionListener { event = value; changed() }
            }, GridBagConstraints().apply {
                gridx = index; gridy = 0; anchor = GridBagConstraints.BASELINE_LEADING
                insets = JBUI.insetsRight(14)
            })
        }
        choices.add(Box.createHorizontalGlue(), GridBagConstraints().apply { gridx = 3; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL })
        summary.isEditable = !summaryLocked
        footer.add(choices)
        if (ownPr || summaryLocked) footer.add(JBTextArea(if (ownPr)
            "This is your pull request. You can comment, but approval or requested changes must come from another reviewer."
            else "This review has already been sent or attempted. Its outcome is kept for a safe retry."
        ).apply {
            isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
            font = JBUI.Fonts.smallFont(); foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
            border = JBUI.Borders.empty(6, 0); rows = 2; alignmentX = LEFT_ALIGNMENT
        })
        footer.add(error.apply { alignmentX = LEFT_ALIGNMENT })
        footer.add(JPanel(BorderLayout()).apply {
            isOpaque = false; alignmentX = LEFT_ALIGNMENT
            add(JBLabel("Only selected comments will be published.").apply { font = JBUI.Fonts.smallFont(); foreground = JBColor.GRAY }, BorderLayout.NORTH)
            add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply { isOpaque = false; border = JBUI.Borders.emptyTop(12); add(submitButton) })
        })
        add(footer, BorderLayout.SOUTH)
        summary.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = changed()
            override fun removeUpdate(e: DocumentEvent) = changed()
            override fun changedUpdate(e: DocumentEvent) = changed()
        })
        submitButton.addActionListener {
            val problem = when {
                event == "REQUEST_CHANGES" && summary.text.isBlank() -> "Add a summary explaining the requested changes."
                existingSummary != null && !summaryLocked && event == "COMMENT" && summary.text.isBlank() -> "Add a summary for this saved review."
                else -> submit(choice())
            }
            if (problem != null) { error.text = problem; error.isVisible = true; revalidate() }
        }
        changed()
        preferredSize = Dimension(JBUI.scale(440), super.getPreferredSize().height.coerceIn(JBUI.scale(330), JBUI.scale(620)))
    }
}
