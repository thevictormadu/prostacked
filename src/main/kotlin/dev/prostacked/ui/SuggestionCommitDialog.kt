package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.LineAnchor
import dev.prostacked.core.PullRequest
import javax.swing.JPanel

internal class SuggestionCommitDialog(project: Project, private val pr: PullRequest, private val anchor: LineAnchor,
                                      private val original: String, private val literal: String) : DialogWrapper(project) {
    private val message = JBTextField("Apply suggestion to ${anchor.path.substringAfterLast('/')}")
    val headline get() = message.text.trim()
    init {
        title = "Commit suggestion · PR #${pr.number}"
        setOKButtonText("Commit suggestion")
        init()
    }
    override fun doValidate() = if (headline.isBlank()) ValidationInfo("Enter a commit message.", message) else null
    override fun getPreferredFocusedComponent() = message
    override fun createCenterPanel() = JPanel(VerticalLayout(JBUI.scale(8))).apply {
        add(JBLabel("Commit directly to ${pr.headRepository} · ${pr.head} on GitHub."))
        add(JBLabel("File · ${anchor.path}"))
        val markdown = if (literal.isEmpty()) "```suggestion\n```" else suggestionMarkdown(literal.removeSuffix("\n"))
        add(JBScrollPane(inlineCommentBody(markdown, original, anchor)).apply {
            preferredSize = JBUI.size(540, 150)
        })
        add(JBLabel("Commit message"))
        add(message)
        add(JBLabel("Your local checkout will stay unchanged."))
    }
}
