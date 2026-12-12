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
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.ui.components.JBLabel
import dev.prostacked.core.*
import kotlinx.coroutines.Job
import java.awt.BorderLayout
import javax.swing.*

/** One full-width diff tab per PR; the tree and native diff toolbar share file selection. */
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
        diff.putContextHints(DiffUserDataKeys.CONTEXT_ACTIONS, navigationActions())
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
        val refresh = object : DumbAwareAction("Refresh diff", "Reload this pull request's files, comments, and checks from GitHub.", AllIcons.Actions.Refresh), TooltipDescriptionProvider {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                val state = service.state
                val local = mode.selectedIndex == 1
                e.presentation.isEnabled = !disposed && state.snapshotFor(tab.key) != null && !state.busy && (local || !state.offline)
                e.presentation.description = if (local) "Reload the diff from your current working-tree edits."
                    else "Reload this pull request's files, comments, and checks from GitHub, keeping the selected file when available." +
                        if (state.offline) " Reconnect to GitHub to refresh." else ""
            }
            override fun actionPerformed(e: AnActionEvent) {
                val state = service.state
                if (disposed || state.busy || state.snapshotFor(tab.key) == null) return
                if (mode.selectedIndex == 1) {
                    FileDocumentManager.getInstance().saveAllDocuments()
                    renderedKey = ""; render(state)
                } else if (!state.offline) service.refreshReview(tab.key)
            }
        }
        return listOf(step(-1, "Previous file", AllIcons.Actions.Back), picker,
            step(1, "Next file", AllIcons.Actions.Forward), Separator.getInstance(), refresh)
    }
    private fun render(state: WorkspaceState) {
        if (disposed) return
        val snapshot = state.snapshotFor(tab.key)
        val file = snapshot?.files?.firstOrNull { it.path == state.selectedDiffPath }
        mode.isEnabled = snapshot != null
        viewed.isSelected = file?.viewed == true
        viewed.text = if (file != null && file.viewed == null) "Viewed status unavailable" else "Mark file viewed"
        viewed.toolTipText = when {
            mode.selectedIndex == 1 -> "Viewed status applies to the published PR diff."
            file?.viewed == null -> "Refresh the PR to load your viewed status from GitHub."
            service.demo -> "Remember this file's viewed state in the demo session."
            else -> "Save this file's viewed state to your GitHub account."
        }
        viewed.isEnabled = snapshot != null && file?.viewed != null && mode.selectedIndex == 0 && !state.busy && !state.offline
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
        renderedKey = key; lastRevision = state.revision; contents = null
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
