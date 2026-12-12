package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Color
import javax.swing.JComponent
import javax.swing.JPanel

internal class PublishedReviewCommentCard(
    comment: ReviewComment, anchor: LineAnchor, original: String?, aiGenerated: Boolean,
    actions: List<JComponent>, editorBackground: () -> Color,
) : ReviewCommentCard(editorBackground) {
    init {
        add(commentHeader(comment.author, null, aiGenerated || comment.isCopilotReview,
            listOf(timestamp(comment.createdAt), location(anchor)).filter(String::isNotBlank).joinToString(" · "), actions,
            severity = comment.copilotSeverity.takeIf { comment.isCopilotReview }), BorderLayout.NORTH)
        add(inlineCommentBody(comment.body, original, anchor))
    }
}

/** A resolved conversation is compact, but its comments use the same cards when expanded. */
internal class PublishedReviewThreadCard(
    private val thread: ReviewThread, private val anchor: LineAnchor, private val original: () -> String?,
    private val knownAiComments: Set<Long>, private val editorBackground: () -> Color,
    private val reply: () -> Unit, private val analyze: () -> Unit,
) : JPanel(VerticalLayout(JBUI.scale(8))) {
    private var expanded = !thread.resolved
    var resized: () -> Unit = {}
    init { isOpaque = false; render() }
    private fun render() {
        removeAll()
        if (!expanded) {
            add(object : ReviewCommentCard(editorBackground) {
                init {
                    add(commentHeader("Resolved thread", "Resolved", knownAiComments.isNotEmpty() || thread.comments.any { it.isCopilotReview },
                        "${thread.comments.size} comments · ${location(anchor)}", listOf(ActionLink("Expand").apply {
                            addActionListener { expanded = true; render() }
                        })))
                }
            })
        } else {
            thread.comments.forEachIndexed { index, comment ->
                val actions = if (index != thread.comments.lastIndex) emptyList() else listOf(
                    ActionLink("Reply").apply { addActionListener { reply() } },
                    ActionLink("Analyze / fix feedback").apply { addActionListener { analyze() } },
                )
                add(PublishedReviewCommentCard(comment, anchor, original(), comment.id in knownAiComments, actions, editorBackground))
            }
            if (thread.resolved) add(ActionLink("Collapse resolved thread").apply { addActionListener { expanded = false; render() } })
        }
        revalidate(); repaint(); resized()
    }
}
