package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*

internal fun reviewActivityPage(s: ReviewSnapshot, comments: JComponent, quote: (String) -> Unit = {}, openThread: (ReviewThread) -> Unit): JComponent {
    val page = ReviewPage()
    page.add(JPanel(BorderLayout(0, JBUI.scale(10))).apply {
        isOpaque = false
        // Same identity layout as the PR page header: title, muted number and state, then branches.
        add(JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
            isOpaque = false
            add(summaryText(s.pr.title).apply { font = JBFont.label().biggerOn(2f).asBold() })
            add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(JBLabel("#${s.pr.number}").apply { foreground = UIUtil.getContextHelpForeground() })
                add(PullRequestStateBadge().apply { setPullRequest(s.pr) })
            }, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(JPanel(VerticalLayout(JBUI.scale(6))).apply {
            isOpaque = false
            add(summaryMuted("${s.pr.head} → ${s.pr.base}").apply { icon = AllIcons.Vcs.Branch })
            add(summaryMuted("Opened by ${s.pr.author}${s.pr.createdAt?.takeIf(String::isNotBlank)?.let { " · ${friendlyDate(it)}" }.orEmpty()}").apply {
                icon = githubAvatar(s.pr.author, s.pr.avatarUrl); toolTipText = createdMillis(s.pr.createdAt)?.let(::exactDate)
            })
        })
        border = JBUI.Borders.emptyBottom(8)
    })
    if (s.localHead != s.pr.headSha) page.add(summaryText("Local HEAD differs from GitHub. This review shows the published PR. Use the Git log for unpublished commits and the Commit tool window for uncommitted edits.").apply {
        foreground = UIUtil.getContextHelpForeground()
    })
    page.add(summarySection("Description"))
    page.add(summaryMarkdown(s.pr.body.ifBlank { "No description provided." }).apply { border = JBUI.Borders.empty(0, 0, 4, 0) })
    val timelineSize = (s.activity?.size ?: s.conversation.size) + s.threads.size
    page.add(summarySection("Activity", timelineSize.takeIf { it > 0 }))
    val events = s.activity ?: s.conversation.map {
        PullRequestActivity(it.id.toString(), "commented", it.author, it.createdAt, "commented", it.body, it.url, avatarUrl = it.avatarUrl)
    }
    if (s.activity == null) page.add(summaryText(if (s.activityError != null)
        "Full activity could not be loaded: ${s.activityError}\nShowing cached discussion comments. Refresh to retry."
        else "Showing cached discussion comments. Refresh when connected to load the full history.").apply { foreground = UIUtil.getContextHelpForeground() })
    val timeline = events.map { it.createdAt to summaryActivityItem(it, quote) } +
        s.threads.map { thread -> thread.comments.firstOrNull()?.createdAt.orEmpty() to summaryThreadItem(thread, openThread) }
    if (timeline.isEmpty()) page.add(summaryMuted("No activity has been reported yet."))
    timeline.sortedBy { it.first }.forEach { page.add(it.second) }
    page.add(summarySection("Comments"))
    page.add(comments)
    return JBScrollPane(page).apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
}

/** Timeline rows share one icon column and spacing so events and review threads line up. */
internal fun activityRow(icon: Icon?, iconTip: String?, header: JComponent, body: JComponent) = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
    isOpaque = false; border = JBUI.Borders.empty(6, 0, 10, 0)
    add(JPanel(BorderLayout()).apply {
        isOpaque = false; preferredSize = JBUI.size(24, 24)
        add(JBLabel(icon).apply { horizontalAlignment = SwingConstants.CENTER; toolTipText = iconTip }, BorderLayout.NORTH)
        add(JPanel(BorderLayout()).apply {
            isOpaque = false; border = JBUI.Borders.empty(6, 11, 0, 11)
            add(JSeparator(SwingConstants.VERTICAL))
        })
    }, BorderLayout.WEST)
    add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        isOpaque = false; add(header, BorderLayout.NORTH); add(body)
    })
}

/** "**alex** requested changes · 2 days ago" on a single line; the exact time is in the tooltip. */
internal fun activityHeader(author: String, avatarUrl: String?, action: String, createdAt: String?, vararg extras: JComponent) =
    JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
        isOpaque = false
        add(JPanel().apply {
            isOpaque = false; layout = BoxLayout(this, BoxLayout.X_AXIS)
            add(com.intellij.ui.SimpleColoredComponent().apply {
                isOpaque = false; ipad = JBUI.emptyInsets(); iconTextGap = JBUI.scale(6)
                icon = githubAvatar(author, avatarUrl)
                append(author, com.intellij.ui.SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                if (action.isNotBlank()) append(" $action")
                toolTipText = "$author $action".trim()
                minimumSize = Dimension(0, preferredSize.height); maximumSize = preferredSize
            })
            extras.forEach { add(Box.createHorizontalStrut(JBUI.scale(6))); add(it) }
            add(Box.createHorizontalGlue())
        })
        add(summaryMuted(friendlyDate(createdAt)).apply { toolTipText = createdMillis(createdAt)?.let(::exactDate) }, BorderLayout.EAST)
    }

private fun summaryActivityItem(event: PullRequestActivity, quote: (String) -> Unit) = activityRow(summaryActivityIcon(event), null,
    activityHeader(event.author, event.avatarUrl, event.title, event.createdAt),
    JPanel(VerticalLayout(JBUI.scale(6))).apply {
        isOpaque = false
        val text = event.body.takeIf(String::isNotBlank)?.let { summaryMarkdown(it).apply { border = JBUI.Borders.empty() } }
        text?.let(::add)
        val links = listOfNotNull(
            if (event.url.startsWith("https://")) ActionLink("View on GitHub").apply {
                icon = AllIcons.Vcs.Vendors.Github; addActionListener { BrowserUtil.browse(event.url) } } else null,
            if (text != null && event.kind in setOf("commented", "reviewed")) ActionLink("Quote reply").apply {
                toolTipText = "Quote this comment in a private draft. Select part of it first to quote only that."
                // Keep focus in the comment while clicking: a selection counts only while it is visibly highlighted.
                isRequestFocusEnabled = false
                addActionListener { quote(quoteMarkdown(event.body, text.selectedText.takeIf { text.isFocusOwner })) }
            } else null)
        if (links.isNotEmpty()) add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            links.forEachIndexed { index, link -> if (index > 0) add(Box.createHorizontalStrut(JBUI.scale(14))); add(link) }
        })
    })

private fun summaryText(value: String) = JBTextArea(value).apply {
    isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
    font = JBFont.label(); border = JBUI.Borders.empty()
}
internal fun summaryMarkdown(value: String) = markdownView(value).apply { font = JBFont.label() }
internal fun summaryMuted(value: String) = JBLabel(value).apply {
    putClientProperty("html.disable", true); foreground = UIUtil.getContextHelpForeground()
    font = JBFont.medium()
}
private fun summarySection(title: String, count: Int? = null) = JPanel(BorderLayout()).apply {
    isOpaque = false; border = JBUI.Borders.empty(14, 0, 6, 0)
    add(JSeparator(), BorderLayout.NORTH)
    add(JPanel(BorderLayout()).apply {
        isOpaque = false; border = JBUI.Borders.emptyTop(14)
        add(JBLabel(title).apply { font = JBFont.label().biggerOn(2f).asBold() })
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
