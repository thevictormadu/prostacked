package dev.prostacked.ui

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.Disposable
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.vcsUtil.VcsUtil
import com.intellij.ui.components.JBLabel
import dev.prostacked.core.*
import java.awt.BorderLayout
import javax.swing.*

/** One full-width diff tab per PR; the tree and native diff toolbar share file selection. */
internal class ReviewDiffPanel(private val service: WorkspaceService, private val tab: ReviewVirtualFile) : JPanel(BorderLayout()), Disposable {
    private val diffHost = JPanel(BorderLayout())
    private var diff: NativeReviewDiffProcessor? = null
    private var chainKey: List<Any?>? = null
    private var synchronizingSelection = false
    private val filename = JBLabel()
    private val commentsLink = com.intellij.ui.components.ActionLink("Comments").apply {
        isVisible = false
        addActionListener { commentsPane.isVisible = !commentsPane.isVisible; updateCommentsToggle(); revalidate(); repaint() }
    }
    private val commentsPane = JPanel(BorderLayout()).apply { isVisible = false }
    private var displayedThreads: List<ReviewThread>? = null
    private var commentsPath: String? = null
    private val viewed = JCheckBox("Mark file viewed")
    private var disposed = false
    private val sourceRequest: SimpleDiffRequest? get() = (diff?.activeRequest as? SimpleDiffRequest)
        ?.takeIf { it.getUserData(DiffReviewContext.KEY)?.file?.path == service.state.selectedDiffPath }
    private val unsubscribe: () -> Unit
    init {
        add(JPanel(BorderLayout(com.intellij.util.ui.JBUI.scale(12), 0)).apply {
            border = com.intellij.util.ui.JBUI.Borders.emptyRight(10)
            add(JPanel(BorderLayout(com.intellij.util.ui.JBUI.scale(12), 0)).apply {
                add(viewed, BorderLayout.WEST)
                add(filename)
            })
            add(row(commentsLink), BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(diffHost)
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
    private fun reviewActions(): List<AnAction> {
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
                        val mapped = content.getNavigatable(position)
                        if (mapped?.canNavigate() == true) { mapped.navigate(true); return@withReviewCheckout }
                        val file = java.nio.file.Path.of(tab.key.root).resolve(request.getUserData(DiffReviewContext.KEY)?.file?.path ?: return@withReviewCheckout)
                        val virtualFile = com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file)
                        if (virtualFile != null) com.intellij.openapi.fileEditor.OpenFileDescriptor(service.project, virtualFile,
                            position.line, position.column).navigate(true)
                        else service.message("The source file is unavailable in this checkout.")
                    }
                }
            }
        }
        return listOf(edit, refresh)
    }
    private fun render(state: WorkspaceState) {
        if (disposed) return
        val snapshot = state.snapshotFor(tab.key)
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
        filename.text = file?.path.orEmpty()
        filename.toolTipText = file?.path
        val repository = state.repository
        if (snapshot == null || repository == null || file == null) {
            clearDiff()
            diffHost.add(JBLabel(if (snapshot == null) "Select this published review to resume." else
                "Select a changed file in the ProStacked panel."))
            diffHost.revalidate(); diffHost.repaint()
            return
        }
        // Comment, draft and viewed-state changes do not rebuild the viewer or interrupt editors.
        val key = listOf(repository, state.account, snapshot.pr.number, snapshot.pr.base,
            snapshot.pr.baseSha, snapshot.pr.headSha, snapshot.files.map { it.copy(viewed = null) })
        if (chainKey != key) {
            clearDiff()
            chainKey = key
            val chain = reviewDiffChain(snapshot.files, file.path) { changedFile, indicator ->
                indicator.checkCanceled()
                val contents = if (service.demo) DemoData.contents(changedFile)
                    else service.diffContents(repository, snapshot, changedFile)
                indicator.checkCanceled()
                createRequest(snapshot, changedFile, contents)
            }
            val processor = NativeReviewDiffProcessor(service.project, chain) { selected ->
                if (!disposed && !synchronizingSelection && service.state.snapshotFor(tab.key) != null &&
                    service.state.selectedDiffPath != selected.path) {
                    synchronizingSelection = true
                    try {
                        service.progress.update(service.session()) { it.copy(file = selected.path) }
                        service.change { it.copy(selectedDiffPath = selected.path, reviewCommentTarget = null) }
                    } finally { synchronizingSelection = false }
                }
            }
            diff = processor
            Disposer.register(this, processor)
            processor.putContextUserData(DiffUserDataKeys.CONTEXT_ACTIONS, reviewActions())
            diffHost.add(processor.component)
            diffHost.revalidate(); diffHost.repaint()
            processor.updateRequest()
        } else if (!synchronizingSelection && diff?.selectedPath != file.path) {
            val index = diff!!.requestChain.requests.indexOfFirst { it.name == file.path }
            if (index >= 0) diff!!.setCurrentRequest(index)
        }
    }
    private fun clearDiff() {
        diff?.takeUnless { it.isDisposed }?.let(Disposer::dispose)
        diff = null; chainKey = null
        diffHost.removeAll()
    }
    private fun createRequest(snapshot: ReviewSnapshot, file: ChangedFile, value: Pair<String, String>): SimpleDiffRequest {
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
        fun current() = !disposed && service.state.snapshotFor(tab.key)?.pr?.let {
            it.headSha == snapshot.pr.headSha && it.baseSha == snapshot.pr.baseSha && it.base == snapshot.pr.base
        } == true && service.state.selectedDiffPath == file.path
        request.putUserData(DiffReviewContext.KEY, DiffReviewContext(service, file, snapshot, ::current,
            { thread -> if (current()) ThreadDialog(service, thread).show() }))
        return request
    }
    private fun updateCommentsToggle() {
        val count = displayedThreads.orEmpty().flatMap { it.comments }.distinctBy { it.id }.size
        commentsLink.text = if (commentsPane.isVisible) "Close all comments" else "View all ($count) comments"
        commentsLink.toolTipText = if (commentsPane.isVisible) "Hide the file comments panel" else
            "Show all published comments for this file, including resolved and outdated conversations."
    }
    override fun dispose() { disposed = true; unsubscribe(); clearDiff() }
}
