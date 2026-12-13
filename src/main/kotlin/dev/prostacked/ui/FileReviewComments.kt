package dev.prostacked.ui

import com.intellij.ide.BrowserUtil
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import javax.swing.JPanel

/** All published conversations remain readable even when GitHub no longer supplies a current line. */
internal fun fileReviewComments(service: WorkspaceService, threads: List<ReviewThread>): JBScrollPane {
    val drafts = service.drafts()
    val content = ReviewPage().apply {
        border = JBUI.Borders.empty(8)
        threads.forEach { thread ->
            add(object : ReviewCommentCard() {
                init {
                    layout = VerticalLayout(JBUI.scale(8))
                    setConversationEmphasis()
                    add(JBLabel(listOfNotNull(
                        if (thread.outdated || thread.line == null) "Outdated · original code changed" else "Line ${thread.line}",
                        if (thread.resolved) "Resolved" else null
                    ).joinToString(" · ")))
                    if (!thread.outdated && thread.line != null) add(ActionLink("Go to line ${thread.line}").apply {
                        addActionListener { service.openReviewThread(thread) }
                    })
                    thread.comments.forEachIndexed { index, comment ->
                        val ai = comment.isCopilotReview || hasKnownAiOrigin(comment, drafts)
                        val card = PublishedReviewCommentCard(comment, null, null, ai,
                            listOf(ActionLink("View on GitHub").apply {
                                icon = com.intellij.icons.AllIcons.Vcs.Vendors.Github
                                isEnabled = comment.url.startsWith("https://")
                                addActionListener { BrowserUtil.browse(comment.url) }
                            }), { background }, service.state.account,
                            change = { target, body, done -> service.changePublishedComment(target, body, done) })
                        card.setThreadCommentStyle(index > 0)
                        add(if (index == 0) card else nestedReplyRow(card))
                    }
                }
            })
        }
    }
    return JBScrollPane(content).apply { preferredSize = JBUI.size(380, 300); border = JBUI.Borders.empty(); horizontalScrollBarPolicy = javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
}
