package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Color
import javax.swing.BorderFactory
import javax.swing.Icon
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
    private val commitSuggestion: CommitSuggestionAction? = null,
    private val generateReply: () -> Unit = {},
    private val prOpen: Boolean = true,
    private val aiEnabled: Boolean = true,
    openTerminal: () -> Unit = {},
    viewFixSummary: () -> Unit = {},
    private val openLayer: () -> Unit = {},
) : ReviewCommentCard(editorBackground) {
    private val draftReplies = JPanel(VerticalLayout(JBUI.scale(8))).apply { isOpaque = false; isVisible = false }
    private val fixBanner = FixSessionBanner(openTerminal, viewFixSummary)
    private var mountedDrafts = emptyList<InlineCommentCard>()
    fun setDraftReplies(replies: List<InlineCommentCard>) {
        if (mountedDrafts == replies) return
        mountedDrafts = replies
        draftReplies.removeAll()
        replies.forEach { it.setNestedReply(true); draftReplies.add(nestedReplyRow(it)) }
        draftReplies.isVisible = replies.isNotEmpty()
        if (replies.isNotEmpty() && !expanded) { expanded = true; render() }
        revalidate(); repaint(); resized()
    }
    fun revealReplies() { if (!expanded) { expanded = true; render() } }
    fun replyResized() { revalidate(); repaint(); resized() }
    private val commentCards = mutableMapOf<Long, PublishedReviewCommentCard>()
    private var expanded = !thread.resolved
    internal var confirmation: CommentConfirmation = ::showCommentConfirmation
    private data class Presentation(val assessment: Assessment? = null, val busy: Boolean = false, val offline: Boolean = false,
        val analyzing: Boolean = false, val fixing: Boolean = false, val demo: Boolean = false, val generatingReply: Boolean = false,
        val committing: SuggestionKey? = null)
    private var presentation = Presentation()
    fun update(assessment: Assessment?, busy: Boolean, offline: Boolean, analyzing: Boolean, fixing: Boolean, fixStatus: String?, demo: Boolean = false, generatingReply: Boolean = false,
               committing: SuggestionKey? = null, fix: FixBannerState = FixBannerState(status = fixStatus)) {
        val bannerHeight = fixBanner.bannerHeight
        fixBanner.update(fix)
        val next = Presentation(assessment, busy, offline, analyzing, fixing, demo, generatingReply, committing)
        if (presentation != next) {
            presentation = next
            if (analyzing || fixing) expanded = true
            render()
        } else if (bannerHeight != fixBanner.bannerHeight) resized()
    }
    private fun action(
        text: String, sparkle: Icon? = null, running: Boolean = false,
        enabled: Boolean = true, description: String, run: () -> Unit,
    ) = (if (sparkle != null) AiActionButton(text, sparkle, running, run) else ActionLink(text).apply {
        autoHideOnDisable = false
        addActionListener {
            runCatching(run).onFailure { com.intellij.openapi.ui.Messages.showErrorDialog(it.message ?: "The action could not be completed.", "ProStacked") }
        }
    }).apply {
        isEnabled = enabled && !presentation.busy && !presentation.offline
        toolTipText = description
    }
    var resized: () -> Unit = {}
    init {
        layout = VerticalLayout(JBUI.scale(8))
        setConversationEmphasis()
        render()
    }
    private fun render() {
        removeAll()
        if (!expanded) {
            add(object : ReviewCommentCard(editorBackground) {
                init {
                    setThreadCommentStyle(false)
                    add(commentHeader("Resolved thread", "Resolved", knownAiComments.isNotEmpty() || thread.comments.any { it.isCopilotReview },
                        "${thread.comments.size} comments · ${location(anchor)}", listOf(ActionLink("Expand").apply { autoHideOnDisable = false;
                            addActionListener { expanded = true; render() }
                        })))
                }
            })
        } else {
            thread.comments.forEachIndexed { index, comment ->
                val canResolve = presentation.demo || (if (thread.resolved) thread.viewerCanUnresolve else thread.viewerCanResolve) == true
                val actions = if (index != 0) emptyList() else listOfNotNull(
                    if (!aiEnabled) null else action(if (presentation.analyzing) "Analyzing…" else "Analyze", sparkle = ProStackedIcons.FeedbackAi, running = presentation.analyzing,
                        description = "Assess this published conversation with AI.", run = analyze),
                    // A merged or closed PR has no branch left to fix.
                    if (!prOpen || !aiEnabled) null else action(if (presentation.fixing) "Fix in terminal…" else "Fix", sparkle = ProStackedIcons.FeedbackAi, running = presentation.fixing, enabled = !presentation.fixing,
                        description = "Open an interactive AI CLI terminal with this feedback and code location. Follow progress there and inspect local edits in the Commit tool window.", run = fix),
                    action("Reply", description = "Write your own reply as a private draft.", run = reply),
                    action(if (thread.resolved) "Reopen" else "Resolve", enabled = canResolve,
                        description = if (canResolve) "${if (thread.resolved) "Reopen" else "Resolve"} this conversation on GitHub. Draft replies are not published."
                            else "GitHub has not granted permission to update this thread. Refresh to recheck.", run = resolve),
                )
                val card = commentCards.getOrPut(comment.id) {
                    PublishedReviewCommentCard(comment, anchor, original(), comment.id in knownAiComments, actions, editorBackground,
                        account, changeComment).also { it.resized = { resized() } }
                }
                card.showLocation = index == 0
                card.commitSuggestion = commitSuggestion?.takeUnless { thread.outdated || thread.resolved || presentation.demo }
                card.updateActions(actions, !presentation.busy && !presentation.offline, presentation.committing)
                card.setThreadCommentStyle(index > 0)
                add(if (index == 0) card else nestedReplyRow(card))
                if (index == 0) add(fixBanner) // Right under the comment being fixed, above any replies.
            }
            presentation.assessment?.let { result ->
                add(object : ReviewCommentCard(editorBackground) {
                    init {
                        setAiEmphasis(true)
                        background = AI_ASSESSMENT_BACKGROUND
                        add(commentHeader("AI assessment", result.verdict, true, "Assessment of published feedback", listOf(
                            ActionLink("Dismiss").apply { autoHideOnDisable = false;
                                toolTipText = "Dismiss this assessment after confirmation; your reply draft is kept"
                                isEnabled = !presentation.busy
                                addActionListener {
                                    confirmation(this, "Dismiss AI Assessment", "Dismiss this assessment? Your drafted reply and local code changes will be kept.", "Dismiss") {
                                        if (!presentation.busy && presentation.assessment == result) dismiss()
                                    }
                                }
                            }
                        )), BorderLayout.NORTH)
                        add(inlineCommentBody(assessmentMarkdown(result), null, null))
                        add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0)).apply {
                            isOpaque = false
                            add(action(if (presentation.generatingReply) "Generating reply…" else "Generate reply",
                                sparkle = ProStackedIcons.GenerateAi, running = presentation.generatingReply,
                                description = "Generate a private reply draft from this assessment.", run = generateReply))
                            result.layer?.let { finding ->
                                add(ActionLink(layerActionText(finding)) { openLayer() }.apply {
                                    autoHideOnDisable = false; isEnabled = !presentation.busy
                                    border = BorderFactory.createEmptyBorder(0, ACTION_GAP, 0, 0)
                                })
                            }
                        }, BorderLayout.SOUTH)

                    }
                })
            }
            add(draftReplies)
            if (thread.resolved) add(ActionLink("Collapse resolved thread").apply { autoHideOnDisable = false; addActionListener { expanded = false; render() } })
        }
        revalidate(); repaint(); resized()
    }
}

internal fun layerActionText(finding: StackFinding) =
    if (finding.pr != null && !(finding.fixed && !finding.above)) "Open PR #${finding.pr}" else MenuText.OPEN_STACK

/** Keep the provider's Markdown and show source references as a readable, separate list. */
internal fun assessmentMarkdown(assessment: Assessment): String = buildString {
    assessment.layer?.let { append("**").append(it.nextStep.replace("*", "\\*").replace("_", "\\_")).append("**\n\n") }
    append(assessment.explanation)
    val evidence = listOfNotNull(assessment.layer?.let { "${it.branch} · ${it.path}:${it.line}" }) + assessment.evidence
    if (evidence.isNotEmpty()) {
        append("\n\n**Evidence**\n\n")
        evidence.forEach { reference ->
            val text = reference.replace('\n', ' ').replace('\r', ' ')
            val fence = "`".repeat((Regex("`+").findAll(text).maxOfOrNull { it.value.length } ?: 0) + 1)
            append("- ").append(fence).append(' ').append(text).append(' ').append(fence).append('\n')
        }
    }
    if (assessment.uncheckedLayers.isNotEmpty()) {
        append("\n\n**Layers not checked**\n\n")
        assessment.uncheckedLayers.forEach { append("- ").append(it.replace("_", "\\_")).append('\n') }
    }
}
