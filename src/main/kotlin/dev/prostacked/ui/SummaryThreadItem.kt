package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*

/** Original feedback leads the conversation; replies remain available without filling the timeline. */
internal fun summaryThreadItem(thread: ReviewThread, open: (ReviewThread) -> Unit): JComponent =
    JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(12, 0, 16, 0)
        val first = thread.comments.firstOrNull()
        add(JBLabel(AllIcons.General.Balloon).apply {
            verticalAlignment = SwingConstants.TOP
            preferredSize = JBUI.size(28, 28)
            toolTipText = first?.author
        }, BorderLayout.WEST)
        add(JPanel(VerticalLayout(JBUI.scale(8))).apply {
            isOpaque = false
            fun header(comment: ReviewComment): JPanel = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(JBLabel(comment.author).apply { font = font.deriveFont(Font.BOLD) })
                add(summaryMuted(ReviewCommentCard.timestamp(comment.createdAt)))
            }
            first?.let { comment ->
                add(header(comment).apply {
                    if (thread.outdated) add(summaryStatusBadge("OUTDATED"))
                    if (thread.resolved) add(summaryStatusBadge("RESOLVED"))
                    comment.copilotSeverity?.takeIf { comment.isCopilotReview }?.let { add(copilotSeverityBadge(it)) }
                })
                add(summaryMarkdown(comment.body).apply { border = JBUI.Borders.empty() })
            }
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                background = JBColor.namedColor("EditorPane.background", JBColor(0xF4F5F7, 0x1E1F22))
                border = BorderFactory.createCompoundBorder(JBUI.Borders.customLine(JBColor.border()), JBUI.Borders.empty(9, 12))
                val filename = thread.path.substringAfterLast('/')
                add(ActionLink(filename).apply {
                    icon = runCatching { FileTypeManager.getInstance().getFileTypeByFileName(filename).icon }.getOrDefault(AllIcons.FileTypes.Any_type)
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
    background = JBColor.namedColor("Badge.background", JBColor(0xE7E8EB, 0x393B40))
    foreground = JBColor.namedColor("Label.infoForeground", JBColor(0x63666C, 0xA8ABB2))
    font = font.deriveFont(Font.PLAIN, font.size2D - 2)
    border = JBUI.Borders.empty(1, 4)
}
