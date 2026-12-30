package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.TerminalFixSummary
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel

internal class FixSummaryDialog(
    project: Project,
    repository: String,
    pullNumber: Int,
    summary: TerminalFixSummary,
    private val reviewChanges: () -> Unit,
    provider: dev.prostacked.core.AiProvider,
) : DialogWrapper(project) {
    private val body = fixSummaryPanel(repository, pullNumber, summary, provider)
    init {
        title = "Fix summary"
        setOKButtonText("Review changes in Commit")
        setCancelButtonText("Close")
        init()
    }
    override fun createCenterPanel(): JComponent = body
    override fun doOKAction() { super.doOKAction(); reviewChanges() }
}

internal fun fixSummaryPanel(repository: String, pullNumber: Int, summary: TerminalFixSummary, provider: dev.prostacked.core.AiProvider? = null): JComponent {
    return aiSummaryPanel(
        "$repository · PR #$pullNumber\nAI-reported summary. Changes remain local and uncommitted.",
        listOf(
            "What changed" to summary.summary,
            "Files changed" to summary.files.joinToString("\n") { "- $it" }.ifEmpty { "No changed files reported." },
            "Validation" to summary.validation.joinToString("\n") { "- $it" }.ifEmpty { "Not reported. Check the terminal before relying on validation." },
            "Anything unresolved" to summary.unresolved.joinToString("\n") { "- $it" }.ifEmpty { "None reported." },
        ),
        "Commit shows all local changes, including any work you had before this fix. The AI session has ended. You can use the shell in the same terminal tab.",
        provider = provider,
    )
}

internal fun aiSummaryPanel(introduction: String, content: List<Pair<String, String>>, footer: String, badge: JComponent? = null, provider: dev.prostacked.core.AiProvider? = null, first: JComponent? = null): JComponent {
    val sections = ReviewPage().apply {
        layout = VerticalLayout(JBUI.scale(12))
        isOpaque = false
        border = JBUI.Borders.empty(8)
        first?.let(::add)
        content.forEach { (title, text) ->
            add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                isOpaque = false
                add(JBLabel(title).apply { font = JBFont.label().asBold() }, BorderLayout.NORTH)
                add(aiMarkdownView(text), BorderLayout.CENTER)
            })
        }
    }
    return JPanel(BorderLayout(0, JBUI.scale(12))).apply {
        border = JBUI.Borders.empty(12)
        preferredSize = JBUI.size(580, 380)
        // Wrapped header/footer text can report a huge minimum height before its first layout.
        // DialogWrapper honours that minimum even when a smaller preferred size is supplied.
        minimumSize = JBUI.size(440, 240)
        add(JPanel(VerticalLayout(JBUI.scale(8))).apply {
            isOpaque = false
            add(dialogParagraph(introduction))
            provider?.let { add(AiProviderBranding.label(it)) }
            badge?.let { add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEADING, 0, 0)).apply { isOpaque = false; add(it) }) }
        }, BorderLayout.NORTH)
        add(JBScrollPane(sections).apply {
            border = JBUI.Borders.empty()
            minimumSize = JBUI.size(100, 100)
            horizontalScrollBarPolicy = javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        }, BorderLayout.CENTER)
        add(dialogParagraph(footer), BorderLayout.SOUTH)
    }
}

internal fun aiMarkdownView(markdown: String) = markdownView(markdown).apply {
    border = JBUI.Borders.empty()
    font = JBFont.label()
    val stylesheet = (document as javax.swing.text.html.HTMLDocument).styleSheet
    val codeBackground = ProStackedColors.codeBackground
    val color = "#%06x".format(codeBackground.rgb and 0xffffff)
    stylesheet.addRule("p { margin-top: 0; margin-bottom: 6px; }")
    stylesheet.addRule("code { font-family: monospace; background-color: $color; }")
    stylesheet.addRule("pre { background-color: $color; margin-top: 4px; margin-bottom: 6px; }")
    caretPosition = 0
}
