package dev.prostacked.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.fileEditor.*
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import dev.prostacked.core.PullRequest
import dev.prostacked.core.ReviewSnapshot
import java.beans.PropertyChangeListener
import javax.swing.JComponent

internal enum class ReviewTabKind { SUMMARY, DIFF, STACK }
internal data class ReviewTabKey(val root: String, val repository: String, val pr: Int?, val kind: ReviewTabKind, val account: String)
internal fun WorkspaceState.snapshotFor(key: ReviewTabKey): ReviewSnapshot? = snapshot?.takeIf {
    repository?.root?.toString() == key.root && repository.slug == key.repository &&
        it.pr.number == key.pr && account == key.account
}
internal class ReviewVirtualFile(val key: ReviewTabKey, val pullRequest: PullRequest?, val owner: WorkspaceService? = null) : LightVirtualFile(when (key.kind) {
    ReviewTabKind.SUMMARY -> "${pullRequest?.title.orEmpty()} #${key.pr}"
    ReviewTabKind.DIFF -> "Diff for Pull Request #${key.pr}"
    ReviewTabKind.STACK -> "ProStacked · Stacks"
})
class ReviewEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is ReviewVirtualFile
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = ReviewEditor((file as ReviewVirtualFile).owner ?: WorkspaceService.get(project), file)
    override fun getEditorTypeId() = "prostacked.review"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}
private class ReviewEditor(private val service: WorkspaceService, private val virtualFile: ReviewVirtualFile) : UserDataHolderBase(), FileEditor {
    private val panel: JComponent = when (virtualFile.key.kind) {
        ReviewTabKind.SUMMARY -> ReviewSummaryPanel(service, virtualFile)
        ReviewTabKind.DIFF -> ReviewDiffPanel(service, virtualFile)
        ReviewTabKind.STACK -> StackOverviewPanel(service)
    }
    override fun selectNotify() {
        val pr = virtualFile.pullRequest ?: return
        val key = virtualFile.key
        service.lastEditor = key.kind
        service.tabs?.select(service)
        val state = service.state
        if (!state.busy && state.account == key.account && state.repository?.slug == key.repository &&
            state.repository.root.toString() == key.root) {
            if (state.snapshot?.pr?.number != key.pr) service.openEditorReview(pr, key.kind)
            else if (!state.reviewDetails) service.change { it.copy(reviewDetails = true) }
        }
    }
    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel
    override fun getName() = virtualFile.name
    override fun getFile() = virtualFile
    override fun setState(state: FileEditorState) {}
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) {}
    override fun removePropertyChangeListener(listener: PropertyChangeListener) {}
    override fun dispose() { Disposer.dispose(panel as Disposable) }
}
