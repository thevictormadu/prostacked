package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*

internal fun reviewActivityPage(s: ReviewSnapshot, comments: JComponent, openThread: (ReviewThread) -> Unit): JComponent {
    val page = ReviewPage()
    page.add(JPanel(BorderLayout(0, JBUI.scale(10))).apply {
        isOpaque = false
        add(JPanel(BorderLayout(JBUI.scale(16), 0)).apply {
            isOpaque = false
            add(summaryText(s.pr.title).apply { font = font.deriveFont(Font.BOLD, font.size2D + 8) })
            add(summaryMuted("#${s.pr.number}").apply {
                font = font.deriveFont(font.size2D + 4); verticalAlignment = SwingConstants.TOP
                border = JBUI.Borders.emptyTop(3)
            }, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(JPanel(VerticalLayout(JBUI.scale(8))).apply {
            isOpaque = false
            add(JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
                isOpaque = false
                add(PullRequestStateBadge().apply { setPullRequest(s.pr) }, BorderLayout.WEST)
                add(summaryText("${s.pr.head} → ${s.pr.base}").apply {
                    font = font.deriveFont(font.size2D - 1); foreground = UIUtil.getContextHelpForeground()
                })
            })
            add(summaryMuted("Opened by ${s.pr.author}${s.pr.createdAt?.takeIf(String::isNotBlank)?.let { " · ${ReviewCommentCard.timestamp(it)}" }.orEmpty()}").apply { icon = githubAvatar(s.pr.author, s.pr.avatarUrl) })
        })
        border = JBUI.Borders.emptyBottom(8)
    })
    if (s.localHead != s.pr.headSha) page.add(summaryText("Local HEAD differs from GitHub. This review shows the published PR. Use Rider's Git log for unpublished commits and the Commit tool window for uncommitted edits.").apply {
        foreground = UIUtil.getContextHelpForeground()
    })
    page.add(summarySection("Description"))
    page.add(summaryMarkdown(s.pr.body.ifBlank { "No description provided." }).apply { border = JBUI.Borders.empty(0, 0, 4, 0) })
    page.add(summarySection("Activity"))
    val events = s.activity ?: s.conversation.map {
        PullRequestActivity(it.id.toString(), "commented", it.author, it.createdAt, "commented", it.body, it.url, avatarUrl = it.avatarUrl)
    }
    if (s.activity == null) page.add(summaryText(if (s.activityError != null)
        "Full activity could not be loaded: ${s.activityError}\nShowing cached discussion comments. Refresh to retry."
        else "Showing cached discussion comments. Refresh when connected to load the full history.").apply { foreground = UIUtil.getContextHelpForeground() })
    val timeline = events.map { it.createdAt to summaryActivityItem(it) } +
        s.threads.map { thread -> thread.comments.firstOrNull()?.createdAt.orEmpty() to summaryThreadItem(thread, openThread) }
    if (timeline.isEmpty()) page.add(summaryMuted("No activity has been reported yet."))
    timeline.sortedBy { it.first }.forEach { page.add(it.second) }
    page.add(summarySection("Comments"))
    page.add(comments)
    return JBScrollPane(page).apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
}

private fun summaryActivityItem(event: PullRequestActivity) = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
    isOpaque = false; border = JBUI.Borders.empty(4, 0, 8, 0)
    add(JPanel(BorderLayout()).apply {
        isOpaque = false; preferredSize = JBUI.size(24, 24)
        add(JBLabel(summaryActivityIcon(event)).apply { horizontalAlignment = SwingConstants.CENTER }, BorderLayout.NORTH)
        add(JPanel(BorderLayout()).apply {
            isOpaque = false; border = JBUI.Borders.empty(6, 11, 0, 11)
            add(JSeparator(SwingConstants.VERTICAL))
        })
    }, BorderLayout.WEST)
    add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        isOpaque = false
        add(JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
            isOpaque = false
            add(JBLabel(event.author).apply { icon = githubAvatar(event.author, event.avatarUrl); putClientProperty("html.disable", true); font = font.deriveFont(Font.BOLD) })
            add(summaryMuted(ReviewCommentCard.timestamp(event.createdAt)), BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(JPanel(VerticalLayout(JBUI.scale(6))).apply {
            isOpaque = false
            add(summaryText(event.title))
            if (event.body.isNotBlank()) add(summaryMarkdown(event.body).apply { border = JBUI.Borders.empty() })
            if (event.url.startsWith("https://")) add(ActionLink("View on GitHub").apply {
                                icon = com.intellij.icons.AllIcons.Vcs.Vendors.Github; addActionListener { BrowserUtil.browse(event.url) } })
        })
    })
}

private fun summaryText(value: String) = JBTextArea(value).apply {
    isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
    font = UIManager.getFont("Label.font").deriveFont(Font.PLAIN); border = JBUI.Borders.empty()
}
internal fun summaryMarkdown(value: String) = markdownView(value).apply { font = UIManager.getFont("Label.font").deriveFont(Font.PLAIN) }
internal fun summaryMuted(value: String) = JBLabel(value).apply {
    putClientProperty("html.disable", true); foreground = UIUtil.getContextHelpForeground()
    font = font.deriveFont(Font.PLAIN, font.size2D - 1)
}
private fun summarySection(title: String, count: Int? = null) = JPanel(BorderLayout()).apply {
    isOpaque = false; border = JBUI.Borders.empty(14, 0, 6, 0)
    add(JSeparator(), BorderLayout.NORTH)
    add(JPanel(BorderLayout()).apply {
        isOpaque = false; border = JBUI.Borders.emptyTop(14)
        add(JBLabel(title).apply { font = font.deriveFont(Font.BOLD, font.size2D + 2) })
        count?.let { add(summaryMuted(it.toString()), BorderLayout.EAST) }
    })
}

/** Older cached timelines lack reviewState; their exact generated titles preserve the distinction. */
internal fun summaryActivityIcon(event: PullRequestActivity): Icon = when (event.kind) {
    "added_to_stack", "removed_from_stack" -> ProStackedIcons.Stack
    "committed" -> AllIcons.Vcs.CommitNode
    "merged" -> AllIcons.Vcs.Merge
    "commented" -> AllIcons.General.Balloon
    "head_ref_force_pushed" -> AllIcons.Actions.Upload
    "head_ref_deleted" -> AllIcons.Actions.GC
    "head_ref_restored", "base_ref_changed" -> AllIcons.Vcs.Branch
    "ready_for_review" -> AllIcons.General.InspectionsOK
    "convert_to_draft", "renamed" -> AllIcons.Actions.Edit
    "closed" -> AllIcons.Actions.Close
    "reopened" -> AllIcons.Actions.Refresh
    "review_requested", "review_request_removed", "assigned", "unassigned" -> AllIcons.General.User
    "reviewed" -> when (event.reviewState?.lowercase() ?: when (event.title) {
        "approved these changes" -> "approved"
        "requested changes" -> "changes_requested"
        else -> "commented"
    }) {
        "approved" -> AllIcons.General.InspectionsOK
        "changes_requested" -> AllIcons.General.Warning
        else -> AllIcons.Actions.Edit
    }
    else -> AllIcons.General.Information
}
