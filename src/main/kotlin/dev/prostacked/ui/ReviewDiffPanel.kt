package dev.prostacked.ui

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.MessageDiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.openapi.Disposable
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.ui.components.JBLabel
import dev.prostacked.core.*
import kotlinx.coroutines.Job
import java.awt.BorderLayout
import javax.swing.*

/** One full-width diff tab per PR; the tool-window tree owns file navigation. */
internal class ReviewDiffPanel(private val service: WorkspaceService, private val tab: ReviewVirtualFile) : JPanel(BorderLayout()), Disposable {
    private val diff = DiffManager.getInstance().createRequestPanel(service.project, this, null)
    private val filename = JBLabel()
    private val mode = JComboBox(arrayOf("Published PR changes", "Local changes"))
    private val viewed = JCheckBox("Mark file viewed")
    private var disposed = false
    private var job: Job? = null
    private var generation = 0
    private var renderedKey = ""
    private var lastRevision = -1
    private var contents: Pair<String, String>? = null
    private val unsubscribe: () -> Unit
    init {
        add(row(mode, viewed, filename), BorderLayout.NORTH)
        add(diff.component)
        add(JBLabel("Select lines → right-click to comment or suggest a change").apply {
            border = com.intellij.util.ui.JBUI.Borders.empty(5, 10)
        }, BorderLayout.SOUTH)
        mode.addActionListener {
            if (mode.selectedIndex == 1) FileDocumentManager.getInstance().saveAllDocuments()
            renderedKey = ""; render(service.state)
        }
        viewed.addActionListener {
            val snapshot = service.state.snapshotFor(tab.key) ?: return@addActionListener
            val path = service.state.selectedDiffPath ?: return@addActionListener
            service.guarded("Updating viewed state") { _, current, _ ->
                check(current.pr.number == snapshot.pr.number) { "The active PR changed." }
                service.github().viewed(current.pr, path, viewed.isSelected)
            }
        }
        unsubscribe = service.listen(::render)
    }
    private fun render(state: WorkspaceState) {
        if (disposed) return
        val snapshot = state.snapshotFor(tab.key)
        val file = snapshot?.files?.firstOrNull { it.path == state.selectedDiffPath }
        mode.isEnabled = snapshot != null
        viewed.isEnabled = snapshot != null && file != null && mode.selectedIndex == 0 && !state.busy && !state.offline
        if (snapshot == null || file == null) {
            job?.cancel(); generation++; renderedKey = ""; contents = null; filename.text = ""
            diff.setRequest(MessageDiffRequest("PR #${tab.key.pr}", if (snapshot == null)
                "This PR is no longer the active checkout. Reopen it from Pull Requests to review."
                else "Select a changed file in the ProStacked panel."))
            return
        }
        val local = mode.selectedIndex == 1
        val key = "${snapshot.pr.baseSha}:${snapshot.pr.headSha}:${file.path}:$local${if (local) ":${state.revision}" else ""}"
        filename.text = file.path
        if (key == renderedKey) {
            if (lastRevision != state.revision) contents?.let { display(snapshot, file, it, local) }
            lastRevision = state.revision
            return
        }
        renderedKey = key; lastRevision = state.revision; contents = null; viewed.isSelected = false
        job?.cancel(); val requestGeneration = ++generation
        diff.setRequest(MessageDiffRequest(file.path, "Loading ${file.path}…"))
        job = service.loadDiff(snapshot, file, local) { result ->
            if (disposed || generation != requestGeneration || service.state.snapshotFor(tab.key)?.pr?.headSha != snapshot.pr.headSha || service.state.selectedDiffPath != file.path) return@loadDiff
            result.onSuccess { contents = it; display(snapshot, file, it, local) }
                .onFailure { renderedKey = ""; diff.setRequest(MessageDiffRequest(file.path, it.message ?: "Could not load this diff. Select the file again to retry.")) }
        }
    }
    private fun display(snapshot: ReviewSnapshot, file: ChangedFile, value: Pair<String, String>, local: Boolean) {
        val factory = DiffContentFactory.getInstance()
        val type = if (file.path.substringAfterLast('.').lowercase() in setOf("cs", "fs", "vb")) PlainTextFileType.INSTANCE
            else FileTypeManager.getInstance().getFileTypeByFileName(file.path)
        val request = SimpleDiffRequest("PR #${snapshot.pr.number} · ${file.path}", factory.create(value.first, type), factory.create(value.second, type),
            if (local) "Local HEAD" else "PR base", if (local) "Working tree" else "Published PR")
        request.putUserData(DiffUserDataKeys.FORCE_READ_ONLY, true)
        fun current() = service.state.snapshotFor(tab.key)?.pr?.headSha == snapshot.pr.headSha
        if (!local) request.putUserData(DiffReviewContext.KEY, DiffReviewContext(service, file, snapshot,
            { anchor, body -> if (current()) ComposeDialog(service, service.newDraft(DraftKind.INLINE, body, anchor)).show() },
            { thread -> if (current()) ThreadDialog(service, thread).show() },
            { draft -> if (current()) ComposeDialog(service, draft).show() }))
        diff.setRequest(request)
    }
    override fun dispose() { disposed = true; generation++; job?.cancel(); unsubscribe() }
}
