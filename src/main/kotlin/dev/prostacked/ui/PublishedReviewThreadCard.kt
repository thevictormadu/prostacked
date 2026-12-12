package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Color
import javax.swing.JComponent
import javax.swing.JPanel

/** A resolved conversation is compact, but its comments use the same cards when expanded. */
internal class PublishedReviewThreadCard(
    private val thread: ReviewThread, private val anchor: LineAnchor, private val original: () -> String?,
    private val knownAiComments: Set<Long>, private val editorBackground: () -> Color,
    private val reply: () -> Unit, private val analyze: () -> Unit,
    private val fix: () -> Unit = {}, private val resolve: () -> Unit = {}, private val dismiss: () -> Unit = {},
    private val account: String = "",
    private val changeComment: PublishedCommentChange? = null,
) : JPanel(VerticalLayout(JBUI.scale(8))) {
    private val commentCards = mutableMapOf<Long, PublishedReviewCommentCard>()
    private var expanded = !thread.resolved
    internal var confirmation: CommentConfirmation = ::showCommentConfirmation
    private val analyzeAnimation = AiReviewAnimation(ProStackedIcons.AnalyzeAi) { repaint() }
    private data class Presentation(val assessment: Assessment? = null, val busy: Boolean = false, val offline: Boolean = false,
        val analyzing: Boolean = false, val fixing: Boolean = false, val fixStatus: String? = null, val demo: Boolean = false)
    private var presentation = Presentation()
    fun update(assessment: Assessment?, busy: Boolean, offline: Boolean, analyzing: Boolean, fixing: Boolean, fixStatus: String?, demo: Boolean = false) {
        val next = Presentation(assessment, busy, offline, analyzing, fixing, fixStatus, demo)
        if (presentation != next) {
            presentation = next
            analyzeAnimation.update(analyzing && isDisplayable)
            if (analyzing || fixing) expanded = true
            render()
        }
    }
    private fun action(text: String, ai: Boolean = false, running: Boolean = false, enabled: Boolean = true, aiIcon: javax.swing.Icon = ProStackedIcons.AnalyzeAi, description: String, run: () -> Unit) = ActionLink(text).apply { autoHideOnDisable = false;
        icon = if (running && aiIcon === ProStackedIcons.AnalyzeAi) analyzeAnimation.icon else if (ai) aiIcon else null
        if (ai) foreground = AiReviewStyle.purple
        disabledIcon = if (running) icon else null
        isEnabled = enabled && !presentation.busy && !presentation.offline
        toolTipText = description
        addActionListener { if (isEnabled) run() }
    }
    var resized: () -> Unit = {}
    init { isOpaque = false; render() }
    override fun addNotify() { super.addNotify(); analyzeAnimation.update(presentation.analyzing) }
    override fun removeNotify() { analyzeAnimation.update(false); super.removeNotify() }
    private fun render() {
        removeAll()
        if (!expanded) {
            add(object : ReviewCommentCard(editorBackground) {
                init {
                    add(commentHeader("Resolved thread", "Resolved", knownAiComments.isNotEmpty() || thread.comments.any { it.isCopilotReview },
                        "${thread.comments.size} comments · ${location(anchor)}", listOf(ActionLink("Expand").apply { autoHideOnDisable = false;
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
                    action(if (presentation.fixing) "Opening terminal…" else "Fix", ai = true, running = presentation.fixing, enabled = !thread.resolved, aiIcon = ProStackedIcons.FixAi,
                        description = "Open an interactive AI CLI terminal with this feedback and code location. Follow progress there and inspect local edits in Rider’s Changes view.", run = fix),
                    action("Reply", description = "Write your own reply as a private draft.", run = reply),
                    action(if (thread.resolved) "Reopen" else "Resolve", enabled = canResolve,
                        description = if (canResolve) "${if (thread.resolved) "Reopen" else "Resolve"} this conversation on GitHub. Draft replies are not published."
                            else "GitHub has not granted permission to update this thread. Refresh to recheck.", run = resolve),
                )
                val card = commentCards.getOrPut(comment.id) {
                    PublishedReviewCommentCard(comment, anchor, original(), comment.id in knownAiComments, actions, editorBackground,
                        account, changeComment).also { it.resized = { resized() } }
                }
                card.updateActions(actions, !presentation.busy && !presentation.offline)
                add(card)
            }
            presentation.assessment?.let { result ->
                add(object : ReviewCommentCard(editorBackground) {
                    init {
                        setAiEmphasis(true)
                        add(commentHeader("AI assessment", result.verdict, true, "Reply saved as a private draft", listOf(
                            ActionLink("Dismiss").apply { autoHideOnDisable = false;
                                icon = com.intellij.icons.AllIcons.Actions.Close
                                toolTipText = "Dismiss this assessment after confirmation; your reply draft is kept"
                                isEnabled = !presentation.busy
                                addActionListener {
                                    confirmation(this, "Dismiss AI Assessment", "Dismiss this assessment? Your drafted reply and local code changes will be kept.", "Dismiss") {
                                        if (!presentation.busy && presentation.assessment == result) dismiss()
                                    }
                                }
                            }
                        )), BorderLayout.NORTH)
                        add(inlineCommentBody(assessmentMarkdown(result, presentation.fixStatus), null, null))

                    }
                })
            }
            if (presentation.assessment == null && presentation.fixStatus != null) add(prose(presentation.fixStatus!!))
            if (thread.resolved) add(ActionLink("Collapse resolved thread").apply { autoHideOnDisable = false; addActionListener { expanded = false; render() } })
        }
        revalidate(); repaint(); resized()
    }
}

/** Keep the provider's Markdown and show source references as a readable, separate list. */
internal fun assessmentMarkdown(assessment: Assessment, fixStatus: String? = null): String = buildString {
    append(assessment.explanation)
    if (assessment.evidence.isNotEmpty()) {
        append("\n\n**Evidence**\n\n")
        assessment.evidence.forEach { reference ->
            val text = reference.replace('\n', ' ').replace('\r', ' ')
            val fence = "`".repeat((Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0) + 1)
            append("- ").append(fence).append(' ').append(text).append(' ').append(fence).append('\n')
        }
    }
    fixStatus?.let { append("\n\n").append(it) }
}
