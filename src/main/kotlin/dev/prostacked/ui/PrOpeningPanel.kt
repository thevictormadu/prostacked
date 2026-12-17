package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.*
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.JPanel
import javax.swing.JTextPane
import javax.swing.SwingConstants
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants

/** The destination page is visible immediately; review controls appear only after a verified published snapshot. */
internal class PrOpeningPanel(back: (() -> Unit)?, cancel: () -> Unit, retry: () -> Unit) : JPanel(BorderLayout()) {
    private val title = JBLabel().apply { font = JBFont.label().asBold(); putClientProperty("html.disable", true) }
    private val branch = JBLabel().apply { foreground = ProStackedColors.secondaryText; putClientProperty("html.disable", true) }
    private val progress = JBLabel().apply {
        horizontalAlignment = SwingConstants.CENTER; iconTextGap = JBUI.scale(8); putClientProperty("html.disable", true)
    }
    private val detail = JTextPane().apply {
        isEditable = false; isOpaque = false; isFocusable = false; border = null
        font = JBFont.label(); foreground = ProStackedColors.secondaryText
        putClientProperty(JTextPane.HONOR_DISPLAY_PROPERTIES, true)
        val centered = SimpleAttributeSet().also { StyleConstants.setAlignment(it, StyleConstants.ALIGN_CENTER) }
        styledDocument.setParagraphAttributes(0, 0, centered, false)
    }
    private val cancelLink = ActionLink("Cancel").apply { addActionListener { cancel() } }
    private val retryLink = ActionLink("Retry").apply { addActionListener { retry() } }
    init {
        border = JBUI.Borders.empty(8, 12)
        add(JPanel(BorderLayout(0, JBUI.scale(12))).apply {
            if (back != null) add(backNavigationRow(backButton("Back to PR list", back)), BorderLayout.NORTH)
            add(column(title, branch))
        }, BorderLayout.NORTH)
        add(JPanel(GridBagLayout()).apply {
            val row = GridBagConstraints().apply {
                gridx = 0; fill = GridBagConstraints.HORIZONTAL; weightx = 1.0; insets = JBUI.insets(0, 12)
            }
            add(progress, row)
            add(detail, row.apply { insets = JBUI.insets(6, 12, 0, 12) })
            add(JPanel(FlowLayout(FlowLayout.CENTER, JBUI.scale(12), 0)).apply { add(cancelLink); add(retryLink) },
                row.apply { insets = JBUI.insets(10, 12, 0, 12) })
        })
    }
    fun lookup(number: Int, busy: Boolean, message: String) {
        title.text = "PR #$number"
        branch.isVisible = false
        progress.text = if (busy) "Finding pull request…" else "Could not open pull request"
        showStatus(busy, message)
    }

    fun update(pr: PullRequest, busy: Boolean, message: String) {
        title.text = "${pr.title} #${pr.number}"; title.toolTipText = title.text
        branch.isVisible = true
        branch.text = "${pr.head} → ${pr.base}"
        progress.text = if (busy) "Loading pull request…" else "Could not open pull request"
        showStatus(busy, message)
    }

    fun preparingCreation(base: String? = null, head: String? = null, error: String? = null) {
        title.text = "New Pull Request"
        branch.isVisible = base != null && head != null
        branch.text = if (branch.isVisible) "$head → $base" else ""
        progress.text = if (error == null) "Preparing pull request…" else "Pull request setup stopped"
        showStatus(error == null, error ?: if (branch.isVisible)
            "Checking for an existing pull request and loading commits and changed files…"
        else "Finding branches, the default base, reviewers and labels…")
    }

    private fun showStatus(busy: Boolean, message: String) {
        progress.icon = if (busy) AnimatedIcon.Default.INSTANCE else AllIcons.General.Warning
        progress.accessibleContext.accessibleName = progress.text
        detail.text = message; detail.caretPosition = 0
        detail.isVisible = message.isNotBlank()
        cancelLink.isVisible = busy; retryLink.isVisible = !busy
        revalidate(); repaint()
    }
}
