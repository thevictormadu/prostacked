package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import dev.prostacked.core.EarlierState
import dev.prostacked.core.FindingCheck
import dev.prostacked.core.FindingStatus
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
    checks: List<FindingCheck> = emptyList(), openThread: (String) -> Unit = {},
) : DialogWrapper(project) {
    private val body = aiReviewSummaryPanel(repository, pullNumber, overview, coverage, drafts, provider, checks) { id ->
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
                                  checks: List<FindingCheck> = emptyList(), openThread: (String) -> Unit = {}): JComponent {
    val incomplete = coverage.contains("Not inspected")
    val open = checks.count { it.status != FindingStatus.ADDRESSED }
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
    }
    return aiSummaryPanel("$repository · PR #$pullNumber", listOf(
        "What the PR does" to overview,
        "${if (checks.isEmpty()) "Findings" else "New findings"} (${drafts.size})" to findings,
        "Review coverage" to "$coverage\n\nTests were not run during this review.",
    ), "Recommendations are advisory. Findings are private drafts; inspect them before submitting a review.", badge, provider,
        checks.takeIf { it.isNotEmpty() }?.let { earlierFindingsPanel(it, openThread) })
}

/** One entry per earlier finding. Published ones link to their conversation, where the evidence sits beside Resolve. */
private fun earlierFindingsPanel(checks: List<FindingCheck>, openThread: (String) -> Unit) = JPanel(VerticalLayout(JBUI.scale(8))).apply {
    isOpaque = false
    add(JBLabel("Earlier findings (${checks.count { it.status == FindingStatus.ADDRESSED }} of ${checks.size} addressed)").apply { font = JBFont.label().asBold() })
    checks.sortedByDescending { it.status.ordinal in 1..2 }.forEach { check ->
        val anchor = check.finding.anchor
        val visibility = if (check.finding.state == EarlierState.PRIVATE) " · private draft" else ""
        add(aiMarkdownView("**${check.status.label}** · `${anchor.path}:${anchor.endLine}`$visibility\n\n> ${reviewExcerpt(check.finding.body)}\n\n${check.explanation}" +
            check.evidence?.let { "\n\nSee `$it`" }.orEmpty()))
        check.finding.thread?.let { thread ->
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                isOpaque = false
                add(ActionLink(if (check.status == FindingStatus.ADDRESSED) "Open conversation to resolve" else "Open conversation") { openThread(thread.id) })
            })
        }
    }
}
