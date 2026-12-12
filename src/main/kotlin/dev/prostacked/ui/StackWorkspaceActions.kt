package dev.prostacked.ui

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import dev.prostacked.core.*
import javax.swing.JComponent

/** Stack writes are explicit toolbar actions; list/detail loading never changes branches. */
internal class StackWorkspaceActions(private val service: WorkspaceService) {
    fun create() = composer(null)
    fun add(stack: PrStack) = composer(stack)
    private fun composer(stack: PrStack?) {
        val repo = service.state.repository ?: return
        if (service.state.busy) return
        fun show(branches: List<String>) {
            if (service.state.repository != repo) return
            val base = stack?.layers?.lastOrNull()?.branch ?: branches.firstOrNull { it == "main" } ?: branches.firstOrNull().orEmpty()
            val excluded = service.state.stacks.flatMap { it.layers }.map { it.branch }.toSet()
            val panel = StackComposerPanel(branches, base, excluded, stack != null)
            com.intellij.ui.ComboboxSpeedSearch(panel.base)
            val dialog = object : DialogWrapper(service.project) {
                init { title = if (stack == null) "New Stack" else "Add Layer"; setOKButtonText(if (stack == null) "Create stack" else "Add layer"); init() }
                override fun createCenterPanel(): JComponent = panel
                override fun doValidate(): ValidationInfo? = panel.validationError()?.let { ValidationInfo(it, panel.search) }
            }
            if (!dialog.showAndGet() || service.state.repository != repo || service.state.busy) return
            val plan = panel.plan
            if (service.demo) {
                val created = stack?.copy(layers = stack.layers + StackLayer(plan.single(), null))
                    ?: PrStack(null, panel.baseBranch, plan.map { StackLayer(it, null) })
                service.rememberStack(created, plan.last()); service.openStack(created); return
            }
            com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
            service.task(if (stack == null) "Creating stack" else "Adding stack layer", { token ->
                if (stack == null) service.stackGateway(repo).create(panel.baseBranch, plan, token)
                else service.stackGateway(repo).addLayer(stack, plan.single(), token)
                service.git(repo).branch()
            }) { branch ->
                val created = stack?.copy(layers = stack.layers + StackLayer(plan.single(), null))
                    ?: PrStack(null, panel.baseBranch, plan.map { StackLayer(it, null) })
                service.rememberStack(created, branch); service.openStack(created)
            }
        }
        if (service.demo) show((service.state.stacks.flatMap { listOf(it.base) + it.layers.map { layer -> layer.branch } } + "main").distinct())
        else service.task("Loading local branches", { _ -> service.git(repo).branches() }, ::show)
    }
    fun operation(stack: PrStack, action: String, mode: StackRebaseMode = StackRebaseMode.WHOLE, selected: String? = null) {
        if (service.state.busy) return
        val repo = service.state.repository ?: return
        if (service.demo) { service.message("Demo: ${if (action == "rebase") mode.label else action}. No Git or GitHub changes were made."); return }
        if (service.state.offline) { service.message("Reconnect before running stack operations."); return }
        val scoped = action == "rebase" && mode in setOf(StackRebaseMode.UPSTACK, StackRebaseMode.DOWNSTACK)
        if (scoped && selected !in stack.layers.map { it.branch }) { service.message("Select a stack layer first."); return }
        val title = if (action == "rebase") mode.label else when(action) {
            "unstack" -> "Unstack locally and on GitHub"; "unstack-local" -> "Remove local stack tracking"
            "continue" -> "Continue rebase"; "abort" -> "Abort rebase"; else -> "${action.replaceFirstChar { it.uppercase() }} stack"
        }
        val description = when(action) {
            "rebase" -> mode.description + if (scoped) " The selected branch ($selected) will be checked out first." else ""
            "push" -> "Push every active layer using the CLI's protected atomic push. This does not create pull requests."
            "sync" -> "Fetch from remote, rebase the layers, push the stack, and synchronize PR state. Local branches will not be pruned."
            "abort" -> "Abort the current rebase and restore its recorded branch states."
            "continue" -> "Continue the paused rebase after you resolve conflicts and stage the resolutions."
            "unstack" -> "Remove the stack grouping locally and on GitHub. Branches and pull requests are kept. GitHub may retain merged or queued PRs in their stack."
            else -> "Remove local stack tracking only. Branches, commits and the GitHub stack are kept."
        }
        if (!confirm(service.project, title, "${stack.layers.joinToString("\n") { it.branch }}\n\n$description", title)) return
        if (service.state.repository != repo || service.state.busy) return
        com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
        service.stackTask(title, { token ->
            service.stackGateway(repo).operation(action, token, service::message, stack, mode, if (scoped) selected else null)
        }) { output ->
            service.message(output.takeLast(3000))
            if (action.startsWith("unstack")) service.forgetStack(stack)
            service.refresh()
        }
    }
}
