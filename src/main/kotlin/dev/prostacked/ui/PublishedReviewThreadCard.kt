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
            listOf(timestamp(comment.createdAt), location(anchor)).filter(String::isNotBlank).joinToString(" · "), emptyList(),
            severity = comment.copilotSeverity.takeIf { comment.isCopilotReview }), BorderLayout.NORTH)
        add(inlineCommentBody(comment.body, original, anchor))
        if (actions.isNotEmpty()) add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, JBUI.scale(10), 0)).apply {
            isOpaque = false; actions.forEach(::add)
        }, BorderLayout.SOUTH)
    }
}

/** A resolved conversation is compact, but its comments use the same cards when expanded. */
internal class PublishedReviewThreadCard(
    private val thread: ReviewThread, private val anchor: LineAnchor, private val original: () -> String?,
    private val knownAiComments: Set<Long>, private val editorBackground: () -> Color,
    private val reply: () -> Unit, private val analyze: () -> Unit,
    private val fix: () -> Unit = {}, private val resolve: () -> Unit = {},
) : JPanel(VerticalLayout(JBUI.scale(8))) {
    private var expanded = !thread.resolved
    private data class Presentation(val assessment: Assessment? = null, val busy: Boolean = false, val offline: Boolean = false,
        val analyzing: Boolean = false, val fixing: Boolean = false, val fixStatus: String? = null, val demo: Boolean = false)
    private var presentation = Presentation()
    fun update(assessment: Assessment?, busy: Boolean, offline: Boolean, analyzing: Boolean, fixing: Boolean, fixStatus: String?, demo: Boolean = false) {
        val next = Presentation(assessment, busy, offline, analyzing, fixing, fixStatus, demo)
        if (presentation != next) { presentation = next; if (analyzing || fixing) expanded = true; render() }
    }
    private fun action(text: String, ai: Boolean = false, running: Boolean = false, enabled: Boolean = true, description: String, run: () -> Unit) = ActionLink(text).apply {
        icon = if (running) com.intellij.ui.AnimatedIcon.Default.INSTANCE else if (ai) ProStackedIcons.ReviewAi else null
        if (ai) foreground = AiReviewStyle.purple
        disabledIcon = if (running) icon else null
        isEnabled = enabled && !presentation.busy && !presentation.offline
        toolTipText = description
        addActionListener { if (isEnabled) run() }
    }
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
                val canResolve = presentation.demo || (if (thread.resolved) thread.viewerCanUnresolve else thread.viewerCanResolve) == true
                val actions = if (index != 0) emptyList() else listOf(
                    action(if (presentation.analyzing) "Analyzing…" else "Analyze", ai = true, running = presentation.analyzing,
                        description = "Analyze this published conversation with AI and save an editable reply draft.", run = analyze),
                    action(if (presentation.fixing) "Fixing…" else "Fix", ai = true, running = presentation.fixing, enabled = !thread.resolved,
                        description = "Use AI to fix this feedback in your local checkout. Inspect and test changes before committing; nothing is pushed or resolved.", run = fix),
                    action("Reply", description = "Write your own reply as a private draft.", run = reply),
                    action(if (thread.resolved) "Reopen" else "Resolve", enabled = canResolve,
                        description = if (canResolve) "${if (thread.resolved) "Reopen" else "Resolve"} this conversation on GitHub. Draft replies are not published."
                            else "GitHub has not granted permission to update this thread. Refresh to recheck.", run = resolve),
                )
                add(PublishedReviewCommentCard(comment, anchor, original(), comment.id in knownAiComments, actions, editorBackground))
            }
            presentation.assessment?.let { result ->
                add(object : ReviewCommentCard(editorBackground) {
                    init {
                        setAiEmphasis(true)
                        add(commentHeader("AI assessment", result.verdict, true, "Reply saved as a private draft"), BorderLayout.NORTH)
                        add(prose(result.explanation + (if (result.evidence.isEmpty()) "" else "\n\nEvidence: " + result.evidence.joinToString()) +
                            (presentation.fixStatus?.let { "\n\n$it" } ?: "")))
                    }
                })
            }
            if (presentation.assessment == null && presentation.fixStatus != null) add(prose(presentation.fixStatus!!))
            if (thread.resolved) add(ActionLink("Collapse resolved thread").apply { addActionListener { expanded = false; render() } })
        }
        revalidate(); repaint(); resized()
    }
}
