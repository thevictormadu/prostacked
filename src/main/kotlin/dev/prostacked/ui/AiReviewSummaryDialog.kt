package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import dev.prostacked.core.CommentCheck
import dev.prostacked.core.CommentStatus
import dev.prostacked.core.ReviewDraft
import java.awt.FlowLayout
import javax.swing.JComponent
import javax.swing.JPanel

internal fun reviewRecommendation(findings: Int, incomplete: Boolean): String = when {
    incomplete -> "Review incomplete"
    findings > 0 -> "Changes recommended"
    else -> "Approval recommended"
}

internal class AiReviewSummaryDialog(
    project: Project, repository: String, pullNumber: Int, overview: String, coverage: String,
    drafts: List<ReviewDraft>, private val openDrafts: () -> Unit, provider: dev.prostacked.core.AiProvider,
    checks: List<CommentCheck> = emptyList(), pending: Int = 0, openThread: (String) -> Unit = {},
) : DialogWrapper(project) {
    private val body = aiReviewSummaryPanel(repository, pullNumber, overview, coverage, drafts, provider, checks, pending) { id ->
        close(CANCEL_EXIT_CODE)
        openThread(id)
    }
    init {
        title = "AI review summary"
        setOKButtonText("Open drafts")
        setCancelButtonText("Close")
        init()
    }
    override fun createCenterPanel(): JComponent = body
    override fun doOKAction() { super.doOKAction(); openDrafts() }
}

internal fun aiReviewSummaryPanel(repository: String, pullNumber: Int, overview: String, coverage: String, drafts: List<ReviewDraft>, provider: dev.prostacked.core.AiProvider? = null,
                                  checks: List<CommentCheck> = emptyList(), pending: Int = 0, openThread: (String) -> Unit = {}): JComponent {
    val incomplete = coverage.contains("Not inspected")
    // Points that were raised before aren't repeated as findings, but they still count.
    val open = checks.count { it.status.open } + pending
    val recommendation = reviewRecommendation(drafts.size + open, incomplete)
    val attention = incomplete || drafts.isNotEmpty() || open > 0
    val badge = JBLabel(recommendation).apply {
        isOpaque = true
        border = JBUI.Borders.empty(4, 8)
        foreground = if (attention) ProStackedColors.recommendationAttentionForeground else ProStackedColors.recommendationClearForeground
        background = if (attention) ProStackedColors.recommendationAttentionBackground else ProStackedColors.recommendationClearBackground
        toolTipText = "AI recommendation only. No review has been submitted."
    }
    val findings = drafts.mapIndexed { index, draft ->
        "${index + 1}. ${draft.anchor?.let { "${it.path}:${it.startLine} · " }.orEmpty()}${draft.body}"
    }.joinToString("\n\n").ifEmpty {
        if (incomplete) "No findings were generated, but the review is incomplete."
        else "No actionable findings were reported in the inspected changes."
    } + if (pending == 0) "" else "\n\nYou also have $pending earlier unpublished ${if (pending == 1) "draft" else "drafts"} on this PR."
    return aiSummaryPanel("$repository · PR #$pullNumber", listOf(
        "What the PR does" to overview,
        "${if (checks.isEmpty() && pending == 0) "Findings" else "New findings"} (${drafts.size})" to findings,
        "Review coverage" to "$coverage\n\nTests were not run during this review.",
    ), "Recommendations are advisory. Findings are private drafts; inspect them before submitting a review.", badge, provider,
        checks.takeIf { it.isNotEmpty() }?.let { commentChecksPanel(it, openThread) })
}

/** One entry per conversation, open ones first. Each links to the conversation, where the result sits beside Resolve. */
private fun commentChecksPanel(checks: List<CommentCheck>, openThread: (String) -> Unit) = JPanel(VerticalLayout(JBUI.scale(8))).apply {
    isOpaque = false
    add(JBLabel("Comments already on the PR (${checks.count { it.status.open }} still open)").apply { font = JBFont.label().asBold() })
    checks.sortedByDescending { if (it.status.open) it.status.ordinal else -1 }.forEach { check ->
        val comment = check.thread.comments.first()
        val location = check.thread.path + check.thread.line?.let { ":$it" }.orEmpty()
        add(aiMarkdownView("**${check.status.label}** · ${comment.author} on `$location`\n\n> ${reviewExcerpt(comment.body)}\n\n${check.explanation}" +
            check.evidence?.let { "\n\nSee `$it`" }.orEmpty()))
        add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            add(ActionLink(if (check.status == CommentStatus.ADDRESSED) "Open conversation to resolve" else "Open conversation") { openThread(check.thread.id) })
        })
    }
}
