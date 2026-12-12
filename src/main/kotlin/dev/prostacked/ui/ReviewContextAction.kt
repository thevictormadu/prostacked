package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import dev.prostacked.core.ReviewAttachment
import dev.prostacked.settings.ReviewContextSettings
import java.nio.file.Path

internal class ReviewContextAction(private val service: WorkspaceService) :
    DumbAwareAction("Attach AI review context", "Attach one local reference file to the current PR's AI review", AllIcons.Actions.Attach) {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    override fun update(e: AnActionEvent) {
        val state = service.state; val pr = state.snapshot?.pr
        val path = if (pr == null) null else state.repository?.let { ReviewContextSettings.get(service.project).path(it.slug, pr.number) }
        e.presentation.isEnabled = pr != null && !state.busy
        e.presentation.text = path?.let { "AI context: ${Path.of(it).fileName}" } ?: "Attach AI review context"
        e.presentation.description = when {
            pr == null -> "Open a pull request to attach a local task brief, Jira export, design, or other reference."
            path != null -> "PR #${pr.number}: $path. Click to replace or remove this attachment. It is sent to AI, never posted to GitHub."
            else -> "Attach one local text file, image, PDF or Word document to PR #${pr.number}. It is sent to AI when you review or analyze feedback."
        }
    }
    override fun actionPerformed(e: AnActionEvent) {
        val state = service.state; val repo = state.repository ?: return; val pr = state.snapshot?.pr ?: return
        if (state.busy) return
        val settings = ReviewContextSettings.get(service.project)
        fun choose() {
            val descriptor = FileChooserDescriptor(true, false, false, false, false, false).apply {
                title = "Attach context to PR #${pr.number}"
                description = "One local reference: UTF-8 text (up to 512 KB), or image/PDF/Word document (up to 10 MB)."
            }
            FileChooser.chooseFile(descriptor, service.project, null) { file ->
                service.task("Attaching AI review context", { _ -> ReviewAttachment.read(Path.of(file.path)) }) { attachment ->
                    settings.set(repo.slug, pr.number, attachment.path.toString())
                    service.message("Attached ${attachment.name} to PR #${pr.number}. Included in subsequent AI requests.")
                }
            }
        }
        if (settings.path(repo.slug, pr.number) == null) { choose(); return }
        val menu = DefaultActionGroup().apply {
            add(object : DumbAwareAction("Replace context file…", null, AllIcons.Actions.Attach) {
                override fun actionPerformed(e: AnActionEvent) = choose()
            })
            add(object : DumbAwareAction("Remove context attachment", "The local file is kept", AllIcons.Actions.Close) {
                override fun actionPerformed(e: AnActionEvent) {
                    settings.set(repo.slug, pr.number, null); service.message("Context attachment removed from PR #${pr.number}.")
                }
            })
        }
        JBPopupFactory.getInstance().createActionGroupPopup("AI context: ${Path.of(settings.path(repo.slug, pr.number)!!).fileName}",
            menu, e.dataContext, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true).showInBestPositionFor(e.dataContext)
    }
}
