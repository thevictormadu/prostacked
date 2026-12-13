package dev.prostacked.ui

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.MessageDiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.openapi.Disposable
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.ComboBoxAction
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.popup.AbstractPopup
import com.intellij.vcsUtil.VcsUtil
import com.intellij.ui.components.JBLabel
import dev.prostacked.core.*
import kotlinx.coroutines.Job
import java.awt.BorderLayout
import javax.swing.*

/** One full-width diff tab per PR; the tree and native diff toolbar share file selection. */
internal class ReviewDiffPanel(private val service: WorkspaceService, private val tab: ReviewVirtualFile) : JPanel(BorderLayout()), Disposable {
    private val diff = DiffManager.getInstance().createRequestPanel(service.project, this, null)
    private val filename = JBLabel()
    private val commentsLink = com.intellij.ui.components.ActionLink("Comments").apply {
        isVisible = false
        addActionListener { commentsPane.isVisible = !commentsPane.isVisible; updateCommentsToggle(); revalidate(); repaint() }
    }
    private val submit = JButton("Submit review").apply { addActionListener { service.reviewActions.publish(this) } }
    private val commentsPane = JPanel(BorderLayout()).apply { isVisible = false }
    private var displayedThreads: List<ReviewThread>? = null
    private var commentsPath: String? = null
    private val viewed = JCheckBox("Mark file viewed")
    private var disposed = false
    private var job: Job? = null
    private var generation = 0
    private var sourceRequest: SimpleDiffRequest? = null
    private var renderedKey = ""
    private val unsubscribe: () -> Unit
    init {
        diff.putContextHints(DiffUserDataKeys.CONTEXT_ACTIONS, navigationActions())
        add(JPanel(BorderLayout(com.intellij.util.ui.JBUI.scale(12), 0)).apply {
            border = com.intellij.util.ui.JBUI.Borders.emptyRight(10)
            add(JPanel(BorderLayout()).apply { add(viewed, BorderLayout.WEST); add(filename) })
            add(row(commentsLink, submit), BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(diff.component)
        add(commentsPane, BorderLayout.EAST)
        add(JBLabel("Hover a line or select several → click + to comment or suggest a change").apply {
            border = com.intellij.util.ui.JBUI.Borders.empty(5, 10)
        }, BorderLayout.SOUTH)
        viewed.addActionListener {
            val path = service.state.selectedDiffPath ?: return@addActionListener
            service.setFileViewed(tab.key, path, viewed.isSelected)
            render(service.state)
        }
        unsubscribe = service.listen(::render)
    }
    private fun navigation(): DiffFileNavigation? = service.state.snapshotFor(tab.key)?.let {
        DiffFileNavigation(it.files, service.state.selectedDiffPath)
    }
    private fun navigationActions(): List<AnAction> {
        fun step(delta: Int, text: String, icon: Icon) = object : DumbAwareAction(text, "Open the ${if (delta < 0) "previous" else "next"} changed file and select it in the ProStacked panel.", icon), TooltipDescriptionProvider {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = !disposed && navigation()?.adjacent(delta) != null }
            override fun actionPerformed(e: AnActionEvent) {
                if (!disposed) navigation()?.adjacent(delta)?.let { service.openDiff(it, true) }
            }
        }
        val picker = object : ComboBoxAction(), DumbAware, TooltipDescriptionProvider {
            init { isSmallVariant = true; setPopupTitle("Changed files") }
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                val nav = navigation()
                e.presentation.text = nav?.label ?: "0/0 files"
                e.presentation.description = "Choose a changed file to review. Type in the menu to find a file by path."
                e.presentation.isEnabled = !disposed && nav?.files?.isNotEmpty() == true
            }
            override fun getMinWidth() = 320
            override fun createActionPopup(group: DefaultActionGroup, context: DataContext, disposeCallback: Runnable?): JBPopup =
                JBPopupFactory.getInstance().createActionGroupPopup("Changed files", group, context,
                    JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true, disposeCallback, 20).apply {
                    (this as? AbstractPopup)?.apply { setSpeedSearchAlwaysShown(); setSpeedSearchEmptyText("Search changed files") }
                    setRequestFocus(true)
                    setMinimumSize(java.awt.Dimension(320, 0))
                }
            override fun createPopupActionGroup(button: JComponent, context: DataContext): DefaultActionGroup = DefaultActionGroup().apply {
                navigation()?.files?.forEach { file ->
                    add(object : DumbAwareAction(file.path, "Open ${file.path}", if (file.path == service.state.selectedDiffPath) AllIcons.Actions.Checked else null) {
                        override fun actionPerformed(e: AnActionEvent) {
                            if (!disposed) navigation()?.files?.firstOrNull { it.path == file.path }?.let { service.openDiff(it, true) }
                        }
                    })
                }
            }
        }
        val refresh = object : DumbAwareAction("Refresh PR", "Reload this pull request's files, comments, and checks from GitHub.", AllIcons.Actions.Refresh), TooltipDescriptionProvider {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                val state = service.state
                e.presentation.isEnabled = !disposed && state.snapshotFor(tab.key) != null && !state.busy && !state.offline
                e.presentation.description = "Reload this pull request's files, comments, and checks from GitHub, keeping the selected file when available." +
                        if (state.offline) " Reconnect to GitHub to refresh." else ""
            }
            override fun actionPerformed(e: AnActionEvent) {
                val state = service.state
                if (disposed || state.busy || state.snapshotFor(tab.key) == null) return
                if (!state.offline) service.refreshReview(tab.key)
            }
        }
        val edit = object : DumbAwareAction("Edit source…", "Open this location in the PR checkout.", AllIcons.Actions.Edit) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                val state = service.state
                e.presentation.isEnabled = !disposed && !state.busy && !state.offline && sourceRequest != null &&
                    state.snapshotFor(tab.key)?.files?.any { it.path == state.selectedDiffPath && it.status != "removed" } == true
            }
            override fun actionPerformed(e: AnActionEvent) {
                val request = sourceRequest ?: return
                val viewer = e.getData(com.intellij.diff.tools.util.DiffDataKeys.DIFF_VIEWER)
                val (side, position) = when (viewer) {
                    is com.intellij.diff.tools.util.side.TwosideTextDiffViewer -> {
                        val caret = viewer.currentEditor.caretModel.logicalPosition
                        viewer.currentSide to com.intellij.diff.util.LineCol(caret.line, caret.column)
                    }
                    is com.intellij.diff.tools.fragmented.UnifiedDiffViewer -> {
                        val caret = viewer.editor.caretModel.logicalPosition
                        val mapped = viewer.transferLineFromOnesideStrict(caret.line) ?: return
                        mapped.second to com.intellij.diff.util.LineCol(mapped.second.select(mapped.first), caret.column)
                    }
                    else -> return
                }
                val content = side.select(request.contents) as? com.intellij.diff.contents.DocumentContent ?: return
                service.withReviewCheckout("Edit source") {
                    if (!disposed && request === sourceRequest && service.state.snapshotFor(tab.key) != null) {
                        val target = content.getNavigatable(position)
                        if (target?.canNavigate() == true) target.navigate(true)
                        else service.message("The source file is unavailable in this checkout.")
                    }
                }
            }
        }
        return listOf(step(-1, "Previous file", AllIcons.Actions.Back), picker,
            step(1, "Next file", AllIcons.Actions.Forward), Separator.getInstance(), edit, refresh)
    }
    private fun render(state: WorkspaceState) {
        if (disposed) return
        val snapshot = state.snapshotFor(tab.key)
        submit.isEnabled = snapshot != null && !state.busy && !state.offline
        val file = snapshot?.files?.firstOrNull { it.path == state.selectedDiffPath }
        val fileThreads = snapshot?.threads.orEmpty().filter { it.path == file?.path }
        commentsLink.isVisible = fileThreads.any { it.comments.isNotEmpty() }
        commentsLink.toolTipText = "Show all published comments for this file, including resolved and outdated conversations."
        if (displayedThreads != fileThreads || commentsPath != file?.path) {
            val changedFile = commentsPath != file?.path
            commentsPath = file?.path; displayedThreads = fileThreads
            commentsPane.removeAll()
            if (fileThreads.isNotEmpty()) commentsPane.add(fileReviewComments(service, fileThreads))
            if (changedFile) commentsPane.isVisible = false
            if (fileThreads.isEmpty()) commentsPane.isVisible = false
            commentsPane.revalidate(); commentsPane.repaint()
        }
        updateCommentsToggle()
        viewed.isSelected = file?.viewed == true
        viewed.text = if (file != null && file.viewed == null) "Viewed status unavailable" else "Mark file viewed"
        viewed.toolTipText = when {
            file?.viewed == null -> "Refresh the PR to load your viewed status from GitHub."
            service.demo -> "Remember this file's viewed state in the demo session."
            else -> "Save this file's viewed state to your GitHub account."
        }
        viewed.isEnabled = snapshot != null && file?.viewed != null && !state.busy && !state.offline
        if (snapshot == null || file == null) {
            sourceRequest = null; job?.cancel(); generation++; renderedKey = ""; filename.text = ""; filename.icon = null
            diff.setRequest(MessageDiffRequest("PR #${tab.key.pr}", if (snapshot == null)
                "Select this published review to resume."
                else "Select a changed file in the ProStacked panel."))
            return
        }
        val key = "${snapshot.pr.baseSha}:${snapshot.pr.headSha}:${file.path}"
        filename.text = file.path
        // Draft updates must not recreate the viewer and interrupt inline editing.
        if (key == renderedKey) return
        sourceRequest = null
        renderedKey = key
        job?.cancel(); val requestGeneration = ++generation
        filename.icon = com.intellij.ui.AnimatedIcon.Default.INSTANCE
        diff.setRequest(MessageDiffRequest(file.path, "Loading ${file.path}…"))
        job = service.loadDiff(snapshot, file) { result ->
            if (disposed || generation != requestGeneration || service.state.snapshotFor(tab.key)?.pr?.headSha != snapshot.pr.headSha || service.state.selectedDiffPath != file.path) return@loadDiff
            filename.icon = null
            result.onSuccess { display(snapshot, file, it) }
                .onFailure { renderedKey = ""; diff.setRequest(MessageDiffRequest(file.path, it.message ?: "Could not load this diff. Select the file again to retry.")) }
        }
    }
    private fun display(snapshot: ReviewSnapshot, file: ChangedFile, value: Pair<String, String>) {
        val factory = DiffContentFactory.getInstance()
        // Give Rider the project and original path so historical documents are registered as
        // diff snapshots. Detached, file-type-only documents cannot bind to its .NET backend.
        // Both sides use the destination path for native line translation after checkout.
        val path = VcsUtil.getFilePath(java.nio.file.Path.of(tab.key.root).resolve(file.path).toString(), false)
        val request = SimpleDiffRequest("PR #${snapshot.pr.number} · ${file.path}",
            factory.create(service.project, value.first, path), factory.create(service.project, value.second, path),
            "PR base", "Published PR")
        request.putUserData(DiffUserDataKeys.FORCE_READ_ONLY, true)
        request.putUserData(DiffUserDataKeys.GO_TO_SOURCE_DISABLE, true)
        fun current() = service.state.snapshotFor(tab.key)?.pr?.let {
            it.headSha == snapshot.pr.headSha && it.baseSha == snapshot.pr.baseSha && it.base == snapshot.pr.base
        } == true && service.state.selectedDiffPath == file.path
        request.putUserData(DiffReviewContext.KEY, DiffReviewContext(service, file, snapshot, ::current,
            { thread -> if (current()) ThreadDialog(service, thread).show() }))
        sourceRequest = request
        diff.setRequest(request)
    }
    private fun updateCommentsToggle() {
        val count = displayedThreads.orEmpty().flatMap { it.comments }.distinctBy { it.id }.size
        commentsLink.text = if (commentsPane.isVisible) "Close all comments" else "View all ($count) comments"
        commentsLink.toolTipText = if (commentsPane.isVisible) "Hide the file comments panel" else
            "Show all published comments for this file, including resolved and outdated conversations."
    }
    override fun dispose() { disposed = true; generation++; job?.cancel(); unsubscribe() }
}
