package dev.prostacked.ui

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*
import javax.swing.event.HyperlinkEvent

internal class ReviewSummaryPanel(private val service: WorkspaceService, private val tab: ReviewVirtualFile) : JPanel(BorderLayout()), Disposable {
    private val generalComments = GeneralCommentsPanel(service, tab.key)
    private val submit = JButton("Submit review").apply { addActionListener { service.reviewActions.publish(this) } }
    private val analyze = button("Analyze feedback") {
        service.state.snapshotFor(tab.key)?.let { service.analyze(it.threads, excludeOutdated = true) }
    }
    private var shown: ReviewSnapshot? = null
    private var initialized = false
    private val unsubscribe: () -> Unit
    init { unsubscribe = service.listen(::render) }
    private fun render(state: WorkspaceState) {
        generalComments.update(state)
        state.discussionDraft?.takeIf { state.snapshotFor(tab.key) != null }?.let { id ->
            SwingUtilities.invokeLater {
                if (service.state.discussionDraft == id && current()) {
                    (components.firstOrNull() as? JTabbedPane)?.selectedIndex = 0
                    generalComments.focusDraft(id)
                    service.change { it.copy(discussionDraft = null) }
                }
            }
        }
        val snapshot = state.snapshotFor(tab.key)
        submit.isEnabled = snapshot != null && !state.busy && !state.offline
        analyze.isVisible = snapshot?.threads?.any { it.eligibleForBulkAnalysis } == true
        analyze.isEnabled = !state.busy && !state.offline && snapshot?.threads?.any { it.eligibleForBulkAnalysis } == true
        analyze.toolTipText = "Analyze current published conversations"
        if (initialized && snapshot == shown) {
            if (snapshot != null) (components.firstOrNull() as? JTabbedPane)?.selectedIndex = if (state.showChecks) 1 else 0
            return
        }
        initialized = true; shown = snapshot
        removeAll()
        if (snapshot == null) {
            add(padded(column(prose("PR #${tab.key.pr} · select this review to resume."),
                button("Open published review") {
                    if (service.state.account == tab.key.account && service.state.repository?.slug == tab.key.repository && service.state.repository?.root?.toString() == tab.key.root)
                        tab.pullRequest?.let(service::openReview)
                })))
        } else {
            val tabs = JTabbedPane()
            tabs.addTab("Summary & Activity", activity(snapshot))
            tabs.addTab("Checks (${snapshot.checks.size})", checks(snapshot))
            tabs.selectedIndex = if (state.showChecks) 1 else 0
            tabs.addChangeListener {
                if (current() && service.state.showChecks != (tabs.selectedIndex == 1))
                    service.change { it.copy(showChecks = tabs.selectedIndex == 1) }
            }
            add(tabs)
            add(row(submit), BorderLayout.SOUTH)
        }
        revalidate(); repaint()
    }
    private fun current() = service.state.snapshotFor(tab.key) != null
    private fun activity(s: ReviewSnapshot): JComponent = JPanel(BorderLayout()).apply {
        add(row(analyze), BorderLayout.NORTH)
        add(reviewActivityPage(s, generalComments) { thread -> if (current()) service.openReviewThread(thread) })
    }
    private fun checks(s: ReviewSnapshot): JComponent = checksPage(s.pr.number, s.checks,
        openBrowser = { BrowserUtil.browse(it.url) },
        viewLog = { check ->
            if (current()) {
                if (service.demo) showText(service.project, check.name, check.summary.ifBlank { "No log output available in this demo." })
                else service.task("Loading job log", { _ -> service.github().jobLog(check.url) }) { showText(service.project, check.name, it) }
            }
        }, demo = service.demo)
    override fun dispose() { unsubscribe() }
}
internal fun markdownView(markdown: String) = JEditorPane("text/html", "").apply {
    isEditable = false; isOpaque = false; border = JBUI.Borders.empty(8, 0)
    putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
    editorKit = MarkdownImageEditorKit()
    val html = githubMarkdownHtml(markdown)
    val color = UIManager.getColor("Label.foreground") ?: Color.GRAY
    text = "<html><head><style>body { color: #${"%06x".format(color.rgb and 0xFFFFFF)}; margin: 0; } pre { white-space: pre-wrap; } a { color: #6c9cfa; }</style></head><body>$html</body></html>"
    addHyperlinkListener { e -> if (e.eventType == HyperlinkEvent.EventType.ACTIVATED && e.url?.protocol in setOf("http", "https")) BrowserUtil.browse(e.url.toString()) }
}
internal class ReviewPage : JPanel(), Scrollable {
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
