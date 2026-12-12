package dev.prostacked.ui

import com.intellij.ide.BrowserUtil
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import javax.swing.JPanel

/** All published conversations remain readable even when GitHub no longer supplies a current line. */
internal fun fileReviewComments(service: WorkspaceService, threads: List<ReviewThread>): JBScrollPane {
    val content = ReviewPage().apply {
        border = JBUI.Borders.empty(8)
        threads.forEach { thread ->
            add(JBLabel(listOfNotNull(
                if (thread.outdated || thread.line == null) "Outdated · original code changed" else "Line ${thread.line}",
                if (thread.resolved) "Resolved" else null
            ).joinToString(" · ")))
            if (!thread.outdated && thread.line != null) add(ActionLink("Go to line ${thread.line}").apply {
                addActionListener { service.openReviewThread(thread) }
            })
            thread.comments.forEach { comment ->
                add(PublishedReviewCommentCard(comment, null, null, comment.isCopilotReview,
                    listOf(ActionLink("View on GitHub").apply {
                        isEnabled = comment.url.startsWith("https://")
                        addActionListener { BrowserUtil.browse(comment.url) }
                    }), { com.intellij.ui.JBColor.PanelBackground }, service.state.account,
                    change = { target, body, done -> service.changePublishedComment(target, body, done) }))
            }
        }
    }
    return JBScrollPane(content).apply { preferredSize = JBUI.size(380, 300); border = JBUI.Borders.empty(); horizontalScrollBarPolicy = javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
}
