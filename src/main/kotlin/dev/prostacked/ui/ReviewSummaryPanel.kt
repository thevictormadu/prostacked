package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*
import javax.swing.event.HyperlinkEvent

internal class ReviewSummaryPanel(private val service: WorkspaceService, private val tab: ReviewVirtualFile) : JPanel(BorderLayout()), Disposable {
    private var shown: ReviewSnapshot? = null
    private var initialized = false
    private val unsubscribe: () -> Unit
    init { unsubscribe = service.listen(::render) }
    private fun render(state: WorkspaceState) {
        val snapshot = state.snapshotFor(tab.key)
        if (initialized && snapshot == shown) return
        initialized = true; shown = snapshot
        removeAll()
        if (snapshot == null) {
            add(padded(column(prose("PR #${tab.key.pr} is not the active checkout. Reopen it before reviewing or commenting."),
                button("Checkout and reopen PR") {
                    if (service.state.repository?.slug == tab.key.repository && service.state.repository?.root?.toString() == tab.key.root)
                        tab.pullRequest?.let(service::openReview)
                })))
        } else {
            val tabs = JTabbedPane()
            tabs.addTab("Summary & Activity", activity(snapshot))
            tabs.addTab("Checks (${snapshot.checks.size})", checks(snapshot))
            add(tabs)
        }
        revalidate(); repaint()
    }
    private fun current() = service.state.snapshotFor(tab.key) != null
    private fun activity(s: ReviewSnapshot): JComponent {
        val page = ReviewPage()
        page.add(JBLabel("${s.pr.title}  #${s.pr.number}").apply {
            putClientProperty("html.disable", true); font = font.deriveFont(Font.BOLD, 22f)
            border = JBUI.Borders.emptyBottom(8)
        })
        page.add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            border = JBUI.Borders.emptyBottom(8)
            add(PullRequestStateBadge().apply { setPullRequest(s.pr) })
            add(JBLabel("  ${s.pr.head} → ${s.pr.base}").apply { putClientProperty("html.disable", true) })
        })
        page.add(JBLabel("Opened by ${s.pr.author}${s.pr.createdAt?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}"))
        if (s.localHead != s.pr.headSha) page.add(prose("Local HEAD differs from GitHub. This review shows the published PR. Use Rider's Git log for unpublished commits and the Commit tool window for uncommitted edits."))
        page.add(markdownView(s.pr.body.ifBlank { "No description provided." }))
        page.add(sectionTitle("Activity"))
        if (s.activity == null) {
            page.add(prose(if (s.activityError != null) "Full activity could not be loaded: ${s.activityError}\nShowing cached discussion comments. Refresh to retry."
                else "Full activity is not in this cached review. Refresh when connected to load the history."))
            s.conversation.forEach { page.add(activityCard(PullRequestActivity(it.id.toString(), "commented", it.author, it.createdAt, "commented", it.body, it.url))) }
        } else {
            if (s.activity.isEmpty()) page.add(prose("No activity has been reported yet."))
            s.activity.forEach { page.add(activityCard(it)) }
        }
        if (s.threads.isNotEmpty()) {
            page.add(sectionTitle("Review conversations"))
            s.threads.forEach { thread ->
                val card = JPanel(BorderLayout()).apply {
                    border = JBUI.Borders.empty(8, 0)
                    add(ActionLink("${thread.path}:${thread.line ?: "outdated"} · ${if (thread.resolved) "Resolved" else "Open"}").apply {
                        addActionListener { if (current()) ThreadDialog(service, thread).show() }
                    }, BorderLayout.NORTH)
                    add(markdownView(thread.comments.lastOrNull()?.let { "**${it.author}**\n\n${it.body}" }.orEmpty()))
                    thread.comments.lastOrNull()?.let { comment ->
                        comment.copilotSeverity?.takeIf { comment.isCopilotReview }?.let {
                            add(JPanel(FlowLayout(FlowLayout.RIGHT, 0, 0)).apply { isOpaque = false; add(copilotSeverityBadge(it)) }, BorderLayout.EAST)
                        }
                    }
                }
                page.add(card)
            }
        }
        page.add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 8)).apply {
            add(button("Add private comment") { if (current()) ComposeDialog(service, service.newDraft(DraftKind.GENERAL, "")).show() })
        })
        return JBScrollPane(page).apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
    }
    private fun activityCard(event: PullRequestActivity): JComponent = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(10, 0)
        add(JBLabel("${event.author} · ${event.title}").apply {
            putClientProperty("html.disable", true)
            icon = when (event.kind) {
                "committed" -> AllIcons.Vcs.CommitNode
                "merged" -> AllIcons.Vcs.Merge
                "reviewed" -> AllIcons.Actions.Checked
                else -> AllIcons.General.Balloon
            }
        }, BorderLayout.NORTH)
        val content = column(JBLabel(event.createdAt).apply { foreground = com.intellij.ui.JBColor.GRAY }, markdownView(event.body))
        if (event.url.startsWith("https://")) content.add(ActionLink("View on GitHub").apply { addActionListener { BrowserUtil.browse(event.url) } })
        add(content)
    }
    private fun checks(s: ReviewSnapshot): JComponent {
        val page = ReviewPage()
        page.add(sectionTitle("Checks for #${s.pr.number}"))
        if (s.checks.isEmpty()) page.add(prose("No checks reported for this commit."))
        s.checks.forEach { check ->
            page.add(row(JBLabel(check.toString()), button("Details") { if (check.url.isNotBlank()) BrowserUtil.browse(check.url) }, button("View log") {
                if (!current()) return@button
                if (service.demo) showText(service.project, check.name, check.summary)
                else service.task("Loading job log", { _ -> service.github().jobLog(check.url) }) { showText(service.project, check.name, it) }
            }))
            page.add(markdownView(check.summary))
        }
        return JBScrollPane(page).apply { border = JBUI.Borders.empty() }
    }
    override fun dispose() { unsubscribe() }
}
private fun sectionTitle(text: String) = JBLabel(text).apply {
    font = font.deriveFont(Font.BOLD, 16f); border = JBUI.Borders.empty(20, 0, 8, 0)
}
internal fun markdownView(markdown: String) = JEditorPane("text/html", "").apply {
    isEditable = false; isOpaque = false; border = JBUI.Borders.empty(8, 0)
    putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
    val html = org.commonmark.renderer.html.HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build()
        .render(org.commonmark.parser.Parser.builder().build().parse(markdown)).replace(Regex("<img[^>]*>"), "[image]")
    val color = UIManager.getColor("Label.foreground") ?: Color.GRAY
    text = "<html><head><style>body { color: #${"%06x".format(color.rgb and 0xFFFFFF)}; margin: 0; } pre { white-space: pre-wrap; } a { color: #6c9cfa; }</style></head><body>$html</body></html>"
    addHyperlinkListener { e -> if (e.eventType == HyperlinkEvent.EventType.ACTIVATED && e.url?.protocol in setOf("http", "https")) BrowserUtil.browse(e.url.toString()) }
}
private class ReviewPage : JPanel(), Scrollable {
    init { layout = com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(8)); border = JBUI.Borders.empty(22, 24) }
    override fun addImpl(component: Component, constraints: Any?, index: Int) {
        if (component is JComponent) component.alignmentX = LEFT_ALIGNMENT
        super.addImpl(component, constraints, index)
    }
    override fun getPreferredScrollableViewportSize() = preferredSize
    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = JBUI.scale(24)
    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = visibleRect.height
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = false
}
