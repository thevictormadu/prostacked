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
    private var shown: ReviewSnapshot? = null
    private var initialized = false
    private val unsubscribe: () -> Unit
    init { unsubscribe = service.listen(::render) }
    private fun render(state: WorkspaceState) {
        generalComments.update(state)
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
    private fun activity(s: ReviewSnapshot): JComponent = reviewActivityPage(s, generalComments) { thread ->
        if (current()) service.openReviewThread(thread)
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
