package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.impl.ActionButton
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import dev.prostacked.settings.ReviewContextSettings
import java.nio.file.Path
import javax.swing.JComponent

internal class ReviewContextAction(private val service: WorkspaceService, private val toolbar: () -> JComponent? = { null }) :
    DumbAwareAction("Attach AI review context", "Attach one local reference file to the current PR's AI review", AllIcons.Actions.Attach) {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    override fun update(e: AnActionEvent) {
        val state = service.state; val pr = state.snapshot?.pr
        e.presentation.isVisible = pr != null
        val path = if (pr == null) null else state.repository?.let { ReviewContextSettings.get(service.project).path(it.slug, pr.number) }
        val attaching = state.attachingContext
        e.presentation.isEnabled = pr != null && !state.busy
        e.presentation.icon = if (attaching) com.intellij.ui.AnimatedIcon.Default.INSTANCE else AllIcons.Actions.Attach
        e.presentation.disabledIcon = if (attaching) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
        e.presentation.text = if (attaching) "Attaching AI context…" else path?.let { "AI context: ${Path.of(it).fileName}" } ?: "Attach AI review context"
        e.presentation.description = when {
            attaching -> "Reading and validating the selected context file…"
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
                service.attachReviewContext(repo, pr.number, Path.of(file.path))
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
        val popup = JBPopupFactory.getInstance().createActionGroupPopup("AI context: ${Path.of(settings.path(repo.slug, pr.number)!!).fileName}",
            menu, e.dataContext, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true)
        // Mouse activation uses the clicked button; keyboard activation finds that same toolbar button.
        fun findButton(root: JComponent): JComponent? = if (root is ActionButton && root.action === this) root
            else root.components.filterIsInstance<JComponent>().firstNotNullOfOrNull(::findButton)
        val anchor = ((e.inputEvent as? java.awt.event.MouseEvent)?.component as? JComponent)?.takeIf { it.isShowing }
            ?: toolbar()?.let(::findButton)?.takeIf { it.isShowing }
        if (anchor != null) popup.showUnderneathOf(anchor) else popup.showInBestPositionFor(e.dataContext)
    }
}
