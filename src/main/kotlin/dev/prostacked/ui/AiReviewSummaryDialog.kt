package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.ReviewDraft
import javax.swing.JComponent

internal fun reviewRecommendation(findings: Int, incomplete: Boolean): String = when {
    incomplete -> "Review incomplete"
    findings > 0 -> "Changes recommended"
    else -> "Approval recommended"
}

internal class AiReviewSummaryDialog(
    project: Project, repository: String, pullNumber: Int, overview: String, coverage: String,
    drafts: List<ReviewDraft>, private val openDrafts: () -> Unit, provider: dev.prostacked.core.AiProvider,
) : DialogWrapper(project) {
    private val body = aiReviewSummaryPanel(repository, pullNumber, overview, coverage, drafts, provider)
    init {
        title = "AI review summary"
        setOKButtonText("Open drafts")
        setCancelButtonText("Close")
        init()
    }
    override fun createCenterPanel(): JComponent = body
    override fun doOKAction() { super.doOKAction(); openDrafts() }
}

internal fun aiReviewSummaryPanel(repository: String, pullNumber: Int, overview: String, coverage: String, drafts: List<ReviewDraft>, provider: dev.prostacked.core.AiProvider? = null): JComponent {
    val incomplete = coverage.contains("Not inspected")
    val recommendation = reviewRecommendation(drafts.size, incomplete)
    val badge = JBLabel(recommendation).apply {
        isOpaque = true
        border = JBUI.Borders.empty(4, 8)
        foreground = if (incomplete || drafts.isNotEmpty()) ProStackedColors.recommendationAttentionForeground else ProStackedColors.recommendationClearForeground
        background = if (incomplete || drafts.isNotEmpty()) ProStackedColors.recommendationAttentionBackground else ProStackedColors.recommendationClearBackground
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
        "Findings (${drafts.size})" to findings,
        "Review coverage" to "$coverage\n\nTests were not run during this review.",
    ), "Recommendations are advisory. Findings are private drafts; inspect them before submitting a review.", badge, provider)
}
