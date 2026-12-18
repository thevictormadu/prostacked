package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*

/** Original feedback leads the conversation; replies remain available without filling the timeline. */
internal fun summaryThreadItem(thread: ReviewThread, open: (ReviewThread) -> Unit): JComponent {
    val first = thread.comments.firstOrNull()
    fun header(comment: ReviewComment, vararg extras: JComponent) =
        activityHeader(comment.author, comment.avatarUrl, if (comment === first) "commented on code" else "", comment.createdAt, *extras)
    val badges = buildList {
        if (thread.outdated) add(summaryStatusBadge("Outdated"))
        if (thread.resolved) add(summaryStatusBadge("Resolved"))
        first?.copilotSeverity?.takeIf { first.isCopilotReview }?.let { add(copilotSeverityBadge(it)) }
    }
    return activityRow(AllIcons.General.Balloon, first?.author, first?.let { header(it, *badges.toTypedArray()) } ?: JPanel().apply { isOpaque = false },
        JPanel(VerticalLayout(JBUI.scale(8))).apply {
            isOpaque = false
            first?.let { add(summaryMarkdown(it.body).apply { border = JBUI.Borders.empty() }) }
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                background = ProStackedColors.editorPaneBackground
                border = BorderFactory.createCompoundBorder(JBUI.Borders.customLine(JBColor.border()), JBUI.Borders.empty(9, 12))
                val filename = thread.path.substringAfterLast('/')
                add(ActionLink(filename).apply {
                    icon = reviewFileIcon(filename)
                    toolTipText = "Open ${thread.path} in the PR diff"
                    addActionListener { open(thread) }
                }, BorderLayout.WEST)
                add(summaryMuted(thread.path.substringBeforeLast('/', "")).apply { toolTipText = thread.path })
                if (!thread.outdated) thread.line?.let { add(summaryMuted(":$it"), BorderLayout.EAST) }
            })
            val replies = JPanel(VerticalLayout(JBUI.scale(10))).apply {
                isOpaque = false; isVisible = false
                border = JBUI.Borders.empty(6, 12)
                thread.comments.drop(1).forEach { comment ->
                    add(JPanel(VerticalLayout(JBUI.scale(4))).apply {
                        isOpaque = false; add(header(comment))
                        add(summaryMarkdown(comment.body).apply { border = JBUI.Borders.empty() })
                    })
                }
            }
            if (thread.comments.size > 1) add(ActionLink("${thread.comments.size - 1} ${if (thread.comments.size == 2) "reply" else "replies"}").apply {
                addActionListener {
                    replies.isVisible = !replies.isVisible
                    text = if (replies.isVisible) "Hide replies" else "${thread.comments.size - 1} ${if (thread.comments.size == 2) "reply" else "replies"}"
                    replies.parent.revalidate(); replies.parent.repaint()
                }
            })
            add(replies)
        })
}

private fun summaryStatusBadge(text: String) = JBLabel(text).apply {
    isOpaque = true
    background = ProStackedColors.badgeBackground
    foreground = ProStackedColors.secondaryText
    font = JBFont.small()
    border = JBUI.Borders.empty(1, 4)
}
