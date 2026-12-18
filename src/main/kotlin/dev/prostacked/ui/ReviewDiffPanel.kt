package dev.prostacked.ui

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffEditorTitleCustomizer
import com.intellij.diff.util.DiffUtil
import com.intellij.util.ui.UIUtil
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.Disposable
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.CheckboxAction
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.vcsUtil.VcsUtil
import com.intellij.ui.components.JBLabel
import dev.prostacked.core.*
import java.awt.BorderLayout
import javax.swing.*

private fun revisionLabel(revision: String) = JBLabel(revision).apply {
    setCopyable(true)
    foreground = EditorColorsManager.getInstance().globalScheme.defaultForeground
}

/** One full-width diff tab per PR; the tree and native diff toolbar share file selection. */
internal class ReviewDiffPanel(private val service: WorkspaceService, private val tab: ReviewVirtualFile) : JPanel(BorderLayout()), Disposable {
    private val diffHost = JPanel(BorderLayout())
    private var diff: NativeReviewDiffProcessor? = null
    private var chainKey: List<Any?>? = null
    private var synchronizingSelection = false
    private var disposed = false
    private val sourceRequest: SimpleDiffRequest? get() = (diff?.activeRequest as? SimpleDiffRequest)
        ?.takeIf { it.getUserData(DiffReviewContext.KEY)?.file?.path == service.state.selectedDiffPath }
    private val hint = JBLabel().apply {
        border = com.intellij.util.ui.JBUI.Borders.compound(com.intellij.util.ui.JBUI.Borders.customLineTop(com.intellij.ui.JBColor.border()),
            com.intellij.util.ui.JBUI.Borders.empty(4, 10))
        componentStyle = com.intellij.util.ui.UIUtil.ComponentStyle.SMALL; fontColor = com.intellij.util.ui.UIUtil.FontColor.BRIGHTER
        icon = com.intellij.icons.AllIcons.General.ContextHelp
    }
    private val unsubscribe: () -> Unit
    init {
        add(diffHost)
        add(hint, BorderLayout.SOUTH)
        unsubscribe = service.listen(::render)
    }
    private fun editSourceAction(): AnAction = object : DumbAwareAction("Edit source…", "Open this location in the PR checkout.", AllIcons.Actions.Edit) {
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
                    val mapped = unifiedSourceLine(viewer, caret.line) ?: return
                    mapped.second to com.intellij.diff.util.LineCol(mapped.first, caret.column)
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

    private fun reviewActions(historical: Boolean): List<AnAction> {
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
        if (historical) return listOf(refresh)
        val viewed = object : CheckboxAction("Mark viewed"), DumbAware {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT

            // The chain caches requests. Read the live flag and ignore clicks during a file switch.
            private fun currentFile(): ChangedFile? {
                val context = sourceRequest?.getUserData(DiffReviewContext.KEY) ?: return null
                if (!context.current()) return null
                return service.state.snapshotFor(tab.key)?.files?.firstOrNull { it.path == context.file.path }
            }

            override fun isSelected(e: AnActionEvent) = currentFile()?.viewed == true

            override fun setSelected(e: AnActionEvent, selected: Boolean) {
                val file = currentFile() ?: return
                if (file.viewed != null && file.viewed != selected) service.setFileViewed(tab.key, file.path, selected)
            }

            override fun update(e: AnActionEvent) {
                super.update(e)
                val file = currentFile()
                val state = service.state
                e.presentation.isEnabled = file?.viewed != null && !state.busy && !state.offline
                e.presentation.description = when {
                    state.offline -> "Reconnect to GitHub to update viewed status."
                    file == null -> "Waiting for the selected file."
                    file.viewed == null -> "Refresh the PR to load viewed status for ${file.path}."
                    service.demo -> "Remember ${file.path} in this demo session."
                    else -> "Update viewed status on GitHub for ${file.path}."
                }
            }
        }
        return listOf(refresh, Separator.getInstance(), viewed)
    }
    private fun render(state: WorkspaceState) {
        if (disposed) return
        val snapshot = state.snapshotFor(tab.key)
        val preview = state.inspection?.preview
        val files = preview?.files ?: snapshot?.files.orEmpty()
        val file = files.firstOrNull { it.path == state.displayedPath }
        hint.text = if (preview == null) "Hover a line or select several, then click + to comment. On the base side, only deleted lines take comments."
            else "Read-only commit · Choose All commits to comment or mark files viewed."
        val repository = state.repository
        if (snapshot == null || repository == null || file == null) {
            clearDiff()
            diffHost.add(JBLabel(if (snapshot == null) "Select this published review to resume." else if (preview != null && files.isEmpty())
                "This commit has no file changes." else "Select a changed file in the ProStacked panel."))
            diffHost.revalidate(); diffHost.repaint()
            return
        }
        // Comment, draft and viewed-state changes do not rebuild the viewer or interrupt editors.
        val key = listOf(repository, state.account, snapshot.pr.number, snapshot.pr.base, snapshot.pr.head,
            snapshot.pr.baseSha, snapshot.pr.headSha, preview?.afterSha, files.map { it.copy(viewed = null) })
        if (chainKey != key) {
            clearDiff()
            chainKey = key
            val chain = reviewDiffChain(files, file.path) { changedFile, indicator ->
                indicator.checkCanceled()
                val contents = if (service.demo) DemoData.contents(changedFile)
                    else service.diffContents(repository, snapshot, changedFile, preview)
                indicator.checkCanceled()
                createRequest(snapshot, changedFile, contents, preview)
            }
            val processor = NativeReviewDiffProcessor(service.project, chain, if (preview == null) editSourceAction() else null) { selected ->
                if (!disposed && !synchronizingSelection && service.state.snapshotFor(tab.key) != null &&
                    chainKey == key && service.state.displayedPath != selected.path) {
                    synchronizingSelection = true
                    try {
                        service.selectDiffPath(selected.path)
                    } finally { synchronizingSelection = false }
                }
            }
            diff = processor
            Disposer.register(this, processor)
            processor.putContextUserData(DiffUserDataKeys.CONTEXT_ACTIONS, reviewActions(preview != null))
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
    private fun createRequest(snapshot: ReviewSnapshot, file: ChangedFile, value: Pair<String, String>,
                              preview: CreationDiffPreview?): SimpleDiffRequest {
        val factory = DiffContentFactory.getInstance()
        // Give Rider the project and original path so historical documents are registered as
        // diff snapshots. Detached, file-type-only documents cannot bind to its .NET backend.
        // Both sides use the destination path for native line translation after checkout.
        val path = VcsUtil.getFilePath(java.nio.file.Path.of(tab.key.root).resolve(file.path).toString(), false)
        val before = if (preview == null) "${snapshot.pr.base} (base)"
            else preview.beforeSha?.let { "${it.take(8)} (parent)" } ?: "Empty tree"
        val after = preview?.let { "${it.afterSha.take(8)} (selected)" } ?: snapshot.pr.head
        val filename = file.path.substringAfterLast('/')
        val request = SimpleDiffRequest("PR #${snapshot.pr.number} · ${file.path}",
            factory.create(service.project, value.first, path), factory.create(service.project, value.second, path),
            before, "$after · $filename")
        DiffUtil.addTitleCustomizers(request, DiffEditorTitleCustomizer { revisionLabel(before) }, DiffEditorTitleCustomizer {
            JPanel(BorderLayout()).apply {
                isOpaque = false
                add(revisionLabel(after), BorderLayout.WEST)
                add(JBLabel(" · $filename").apply {
                    setCopyable(true)
                    foreground = UIUtil.getContextHelpForeground()
                    toolTipText = file.path
                })
            }
        })
        request.putUserData(DiffUserDataKeys.FORCE_READ_ONLY, true)
        request.putUserData(DiffUserDataKeys.GO_TO_SOURCE_DISABLE, true)
        if (preview != null) return request
        fun current() = !disposed && service.state.inspection == null && service.state.snapshotFor(tab.key)?.pr?.let {
            it.headSha == snapshot.pr.headSha && it.baseSha == snapshot.pr.baseSha && it.base == snapshot.pr.base
        } == true && service.state.selectedDiffPath == file.path
        request.putUserData(DiffReviewContext.KEY, DiffReviewContext(service, file, snapshot, ::current,
            { thread -> if (current()) ThreadDialog(service, thread).show() }))
        return request
    }
    override fun dispose() { disposed = true; unsubscribe(); clearDiff() }
}
