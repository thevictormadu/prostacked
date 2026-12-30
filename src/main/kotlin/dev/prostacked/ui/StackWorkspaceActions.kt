package dev.prostacked.ui

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import dev.prostacked.core.*
import javax.swing.JComponent

/** Stack writes are explicit toolbar actions; list/detail loading never changes branches. */
internal class StackWorkspaceActions(private val service: WorkspaceService) {
    fun checkoutStack() {
        val state = service.state
        val stack = state.stack ?: return
        val repo = state.repository ?: return
        if (!state.canRegisterStack() || state.busy) return
        val message = "Fetch the layers of stack #${stack.number} and set up local tracking? GitHub CLI may switch branches."
        if (!confirm(service.project, "Check out stack", message, "Check out stack")) return
        if (service.state != state) return
        saveWorkspaceDocuments()
        service.stackTask("Check out stack", { token ->
            service.stackGateway(repo).checkoutStack(stack, state.branch, token, service::message)
        }, stack) {
            if (service.state.repository == repo && service.state.stack == stack) service.refreshStackDetails(stack)
        }
    }

    fun add(stack: PrStack) {
        val repo = service.state.repository ?: return
        loadComposer(stack) { panel ->
            val dialog = object : DialogWrapper(service.project) {
                init {
                    title = "Add Layers"
                    panel.onPlanChanged = { setOKButtonText(addLayersLabel(panel.plan.size)) }
                    setOKButtonText(addLayersLabel(panel.plan.size))
                    init()
                }
                override fun createCenterPanel(): JComponent = standardDialogPanel(panel)
                override fun doValidate(): ValidationInfo? = panel.validationError()?.let { ValidationInfo(it, panel.search) }
            }
            if (dialog.showAndGet() && service.state.repository == repo) {
                submitComposer(stack, panel) { service.openStack(it) }
            }
        }
    }

    fun loadComposer(stack: PrStack?, ready: (StackComposerPanel) -> Unit) {
        val repo = service.state.repository ?: return
        if (service.state.busy) return
        fun show(loaded: Pair<List<BranchRef>, ComposerBranches>) {
            if (service.state.repository != repo) return
            val (refs, details) = loaded
            val branches = refs.map { it.name }
            val base = stack?.layers?.lastOrNull()?.branch ?: details.defaultBranch?.takeIf { it in branches }
                ?: branches.firstOrNull { it == "main" } ?: branches.firstOrNull().orEmpty()
            val excluded = service.state.stacks.flatMap { it.layers }.map { it.branch }.toSet()
            ready(StackComposerPanel(branches, base, excluded, stack != null, stack, service, details))
        }
        if (service.demo) show((service.state.stacks.flatMap { listOf(it.base) + it.layers.map { layer -> layer.branch } } + "main").distinct()
            .map { BranchRef(it, "refs/heads/$it", true) } to ComposerBranches(defaultBranch = "main"))
        else service.task("Loading branches", { token -> composerBranches(service.git(repo), repo.remote, token) }, ::show)
    }

    fun submitComposer(stack: PrStack?, panel: StackComposerPanel, onCreated: (PrStack) -> Unit) {
        val repo = service.state.repository ?: return
        if (service.state.busy) return
        val occupied = service.state.stacks.flatMap { it.layers }.map { it.branch }.toSet()
        val problem = panel.validationError() ?: panel.baseProblem(occupied) ?: panel.plan.firstOrNull { it in occupied }?.let { "$it already belongs to a stack." }
        if (problem != null) {
            panel.error.text = problem
            return
        }
        panel.error.text = ""
        val plan = panel.plan
        val baseBranch = panel.baseBranch
        val created = stack?.copy(layers = stack.layers + plan.map { StackLayer(it, null) })
            ?: PrStack(null, baseBranch, plan.map { StackLayer(it, null) })
        fun submit(replay: StackReplay?) {
            if (!service.demo) saveWorkspaceDocuments()
            fun restack(token: Cancellation) {
                if (replay == null) return
                StackModification(repo, service.runner).prepareBranches(baseBranch, plan, replay, token)
                service.message("Restacked locally. Backups saved under ${replay.backup}/")
            }
            if (stack != null) {
                service.stackTask("Adding stack layer", { token ->
                    if (service.demo) StackAddResult(created, plan) else {
                        restack(token)
                        service.stackGateway(repo).addLayers(stack, plan, token, service::message)
                    }
                }, stack = created) { result ->
                    // Keep the layers that were added even when a later one failed.
                    service.rememberStack(result.stack, if (service.demo) plan.last() else service.state.branch)
                    onCreated(result.stack)
                }
                return
            }
            service.stackTask("Creating stack", { token ->
                if (service.demo) plan.last() else {
                    restack(token)
                    service.stackGateway(repo).create(baseBranch, plan, token, service::message)
                    service.git(repo).branch()
                }
            }, stack = created) { branch ->
                service.rememberStack(created, branch)
                onCreated(created)
            }
        }
        if (service.demo) { submit(null); return }
        val remotePlan = panel.remotePlan
        if (remotePlan.isNotEmpty() && !confirm(service.project, "Track remote branches?",
                "${remotePlan.joinToString(", ")} ${if (remotePlan.size == 1) "exists" else "exist"} only on ${repo.remote}. " +
                    "ProStacked will create local branches tracking them.\n\n" +
                    "Restacking or syncing the stack later can rewrite and force-push these branches. " +
                    "Only stack branches you own or have agreed to update.", "Track and continue")) return
        var tracked = emptyList<String>()
        fun untrack() { if (tracked.isNotEmpty()) service.task("Removing tracked branches", { _ -> tracked.forEach { service.git(repo).git("branch", "-D", it) } }) {} }
        service.task("Checking branch ancestry", { token ->
            val git = service.git(repo)
            val created = git.exclusive { git.trackRemoteBranches(listOf(baseBranch) + plan, repo.remote) }
            try { created to git.composerReplay(baseBranch, plan, token) }
            catch (e: Exception) { created.forEach { runCatching { git.git("branch", "-D", it) } }; throw e }
        }) { (created, replay) ->
            tracked = created
            if (service.state.repository != repo || service.state.busy) return@task
            if (replay != null && !confirm(service.project, "Restack existing branches?",
                    "These branches need new parents. This rewrites local history before running gh stack. " +
                        "The local changes remain if the CLI fails. Published branches may need a force push.\n\n" +
                        replay.changes.entries.joinToString("\n") { (name, status) -> "$name · $status" } +
                        "\n\nOriginal tips will be saved under ${replay.backup}/",
                    if (stack == null) "Restack and create" else "Restack and add")) { untrack(); return@task }
            if (service.state.repository == repo && !service.state.busy) submit(replay)
        }
    }

    fun fold(stack: PrStack, mode: StackFold, selected: String) {
        val repo = service.state.repository ?: return
        val plan = mode.plan(stack, selected) ?: return
        val backend = StackModification(repo, service.runner)
        fun current() = service.state.let { it.repository == repo && it.stack == stack && !it.busy && !it.offline }
        if (service.demo || !current()) return
        saveWorkspaceDocuments()
        service.task("Previewing stack fold", { token ->
            val snapshot = backend.snapshot(stack)
            val preview = backend.preview(snapshot, plan.edits, token)
            val git = service.git(repo)
            val counts = plan.combined.associate { layer ->
                layer.branch to git.layerCounts(snapshot.bases.getValue(layer.branch), snapshot.heads.getValue(layer.branch), token)
            }
            Triple(snapshot, preview, counts)
        }) { (snapshot, preview, counts) ->
            if (!current()) return@task
            fun describe(layer: StackLayer) = layer.branch + (layer.pr?.let { "  ·  PR #$it" } ?: "  ·  Local")
            val target = plan.target.branch
            val rewritten = preview.heads.filter { (name, head) -> name != target && snapshot.heads[name] != head }
            val facts = buildList {
                add("Keep" to describe(plan.target))
                add("Fold in" to plan.combined.drop(1).joinToString("\n") { "${describe(it)}  ·  ${counts.getValue(it.branch).text(true)}" })
                add("Result" to "$target  ·  ${preview.counts.getValue(target).text()}")
                if (rewritten.isNotEmpty()) add("Replayed layers" to stack.layers.filter { it.branch in rewritten }.joinToString("\n", transform = ::describe))
                add("GitHub" to "Folded branches and PRs are kept. Pushing updates the remaining stack. Review the separate PRs before closing them.")
            }
            val panel = OperationDialogPanel("Combine these layers locally in commit order. ProStacked saves the original branch tips for recovery.", facts)
            if (!FormDialog(service.project, mode.label.removeSuffix("…"), panel, "Fold locally").showAndGet() || !current()) return@task
            saveWorkspaceDocuments()
            service.stackTask("Folding stack layers", { token ->
                val updated = backend.apply(snapshot, plan.edits, token, service::message)
                updated to service.git(repo).branch()
            }, stack, needsStackCli = false) { (updated, checkout) ->
                if (service.state.repository == repo) {
                    service.rememberStack(updated, checkout)
                    service.openStack(updated, target)
                }
            }
        }
    }

    fun push(stack: PrStack) {
        val repo = service.state.repository ?: return
        if (service.state.busy || service.state.offline) return
        fun show(details: StackDetails) {
            if (service.state.repository != repo || service.state.stack?.let { sameStack(it, stack) } != true) return
            // Pushing now would put the commits GitHub just rebased away back on the branches.
            if (details.newerOnGitHub.isNotEmpty()) {
                service.change { it.copy(stackDetails = details.takeIf { d -> d.stack == it.stack } ?: it.stackDetails) }
                service.stackActionUnavailable("GitHub has newer versions of ${details.newerOnGitHub.joinToString { it.layer.branch }}. Choose Update from GitHub before pushing.")
                return
            }
            val panel = StackPushPanel(repo, details)
            val dialog = object : DialogWrapper(service.project) {
                init { title = "Push Stack"; setOKButtonText("Push Stack"); init(); setOKActionEnabled(panel.validationError() == null) }
                override fun createCenterPanel(): JComponent = standardDialogPanel(panel)
                override fun doValidate(): ValidationInfo? = panel.validationError()?.let { ValidationInfo(it, panel) }
            }
            if (!dialog.showAndGet() || service.state.busy || service.state.repository != repo) return
            val readiness = panel.readiness
            if (service.demo) {
                service.change { state -> state.copy(pulls = state.pulls.map { pr -> readiness[pr.head]?.let { pr.copy(draft = !it) } ?: pr },
                    stackDetails = details.copy(layers = details.layers.map { layer -> readiness[layer.layer.branch]?.let { layer.copy(draft = !it) } ?: layer })) }
                service.message("Demo: stack pushed and review states updated. No GitHub changes were made.")
                service.reportStackFeedback(stackSubmissionFeedback(StackSubmissionResult("Simulated stack push", emptyList()), false)
                    .copy(stack = stack, repository = repo.slug))
                return
            }
            saveWorkspaceDocuments()
            service.stackTask("Pushing stack", { token -> StackSubmission(repo, service.runner).submit(stack, readiness, token, service::message, details.branch) }, stack = stack) {
                service.refresh()
            }
        }
        if (service.demo) show(service.state.stackDetails ?: StackDetails(stack, stack.layers.map { layer ->
            StackLayerDetails(layer, service.state.pulls.firstOrNull { it.number == layer.pr }?.draft)
        }, service.state.branch))
        else service.task("Loading stack review states", { token -> StackDetailsLoader(repo, service.runner, token).load(stack) }, ::show)
    }
    fun unstack(stack: PrStack, onGitHub: Boolean = true) {
        val repo = service.state.repository ?: return
        if (service.state.busy || service.state.offline) return
        fun show(preview: StackRemovalPreview) {
            if (service.state.repository != repo || service.state.stack?.let { sameStack(it, stack) } != true) return
            val panel = StackUnstackPanel(repo, preview, service)
            if (!onGitHub) panel.github.doClick()
            val dialog = object : DialogWrapper(service.project) {
                init { title = "Unstack"; setOKButtonText("Unstack"); init() }
                override fun createCenterPanel(): JComponent = standardDialogPanel(panel)
            }
            if (!dialog.showAndGet() || service.state.busy || service.state.repository != repo) return
            val options = panel.options
            if (service.demo) {
                if (options.closePulls) service.change { state -> state.copy(pulls = state.pulls.map { pr ->
                    if (preview.openPulls.any { it.number == pr.number }) pr.copy(state = "closed") else pr
                }) }
                if (options.deleteLocal && service.state.branch in preview.localHeads) service.change { it.copy(branch = stack.base) }
                service.forgetStack(stack)
                service.reportStackFeedback(stackRemovalFeedback(StackRemovalResult(true, listOf("Simulated unstack; no Git or GitHub changes were made.")))
                    .copy(stack = stack, repository = repo.slug)); return
            }
            saveWorkspaceDocuments()
            service.stackTask("Unstacking", { token -> StackRemoval(repo, service.runner).execute(preview, options, token, service::message) }, stack = stack) { result ->
                if (result.unstacked) service.forgetStack(stack)
                service.refresh()
            }
        }
        if (service.demo) show(StackRemovalPreview(stack, service.state.branch,
            stack.layers.associate { it.branch to "demo" }, stack.layers.associate { it.branch to "demo" },
            stack.layers.mapNotNull { layer -> layer.pr?.let { StackRemovalPull(layer.branch, it, "demo") } }))
        else service.task("Loading unstack options", { token -> StackRemoval(repo, service.runner).prepare(stack, token) }, ::show)
    }
    fun operation(stack: PrStack, action: String, mode: StackRebaseMode = StackRebaseMode.WHOLE, selected: String? = null) {
        if (action == "push") { push(stack); return }
        if (action in setOf("unstack", "unstack-local")) { unstack(stack, action == "unstack"); return }
        if (service.state.busy) return
        val repo = service.state.repository ?: return
        if (service.state.offline && action !in setOf("continue", "abort", "unstack-local")) { service.stackActionUnavailable("Reconnect before running this stack operation."); return }
        if (action == "sync" && !service.demo) {
            val branch = service.state.branch
            service.task("Checking merged branches", { token ->
                val preview = runCatching { service.stackGateway(repo).prunePreview(stack, token) }
                token.check()
                preview.getOrElse { StackPrunePreview(blocker = "Could not verify merged branches. Refresh before pruning.") }
            }) { preview ->
                if (service.state.repository == repo && service.state.stack == stack && service.state.branch == branch &&
                    service.state.canOperateStack()) confirmOperation(repo, stack, action, mode, selected, preview)
            }
        } else confirmOperation(repo, stack, action, mode, selected, null)
    }

    private fun confirmOperation(repo: Repository, stack: PrStack, action: String, mode: StackRebaseMode,
                                 selected: String?, preview: StackPrunePreview?) {
        val scoped = action == "rebase" && mode in setOf(StackRebaseMode.UPSTACK, StackRebaseMode.DOWNSTACK)
        if (scoped && selected !in stack.layers.map { it.branch }) { service.stackActionUnavailable("Select a stack layer first."); return }
        val title = if (action == "rebase") mode.label else when(action) {
            "unstack" -> "Unstack locally and on GitHub"; "unstack-local" -> "Remove local stack tracking"
            "continue" -> "Continue rebase"; "abort" -> "Abort rebase"; else -> "${action.replaceFirstChar { it.uppercase() }} stack"
        }
        val description = when(action) {
            "rebase" -> mode.description + if (scoped) " The selected branch ($selected) will be checked out first." else ""
            "push" -> "Push every active layer using the CLI's protected atomic push. This does not create pull requests."
            "sync" -> "Fetch from remote, rebase the layers, push the stack, and synchronize PR state. Pruning only removes local branches. Remote branches and stack history are preserved."
            "abort" -> "Abort the current rebase and restore its recorded branch states."
            "continue" -> "Continue the paused rebase after you resolve conflicts and stage the resolutions."
            "unstack" -> "Remove the stack grouping locally and on GitHub. Branches and pull requests are kept. GitHub may retain merged or queued PRs in their stack."
            else -> "Remove local stack tracking only. Branches, commits and the GitHub stack are kept."
        }
        val checkout = service.state.branch
        val affected = affectedStackLayers(stack, mode, selected)
        val pruning = preview?.let { StackPruneControl(it) }
        fun command() = listOf("gh", "stack") + stackOperationArguments(action, repo.remote, mode, pruning?.selected == true)
        val panel = OperationDialogPanel(description,
            listOf("Checkout" to checkout, "Repository" to repo.slug, "Remote" to repo.remote, "Base branch" to stack.base),
            stack, affected, cleanup = pruning, command = command(), service = service)
        pruning?.checkbox?.addItemListener { panel.updateCommand(command()) }
        if (!FormDialog(service.project, title, panel, title).showAndGet()) return
        if (service.state.repository != repo || service.state.busy || service.state.stack != stack || service.state.branch != checkout) {
            service.stackActionUnavailable("The checkout or stack changed. Reopen the preview.")
            return
        }
        val prune = preview?.takeIf { pruning?.selected == true }
        if (service.demo) {
            if (action in setOf("continue", "abort")) service.finishDemoRebase(stack)
            service.reportStackFeedback(stackSuccessFeedback(title, "Simulated operation; no Git or GitHub changes were made.", false)
                .copy(stack = stack, repository = repo.slug))
            return
        }
        saveWorkspaceDocuments()
        service.stackTask(title, { token ->
            service.stackGateway(repo).operation(action, token, service::message, stack, mode, if (scoped) selected else null, checkout, prune)
        }, stack = stack) {
            if (action.startsWith("unstack")) service.forgetStack(stack)
            service.refresh()
        }
    }
}

internal fun addLayersLabel(count: Int) = when (count) { 0 -> "Add layers"; 1 -> "Add 1 layer"; else -> "Add $count layers" }

/** Local and remote-tracking branches, most recent first; the remote is fetched first when reachable. */
internal fun composerBranches(git: GitWorkspace, remote: String, token: Cancellation): Pair<List<BranchRef>, ComposerBranches> {
    runCatching { git.runner.run(git.root, listOf("git", "fetch", "--no-tags", "--quiet", remote), cancellation = token) }
    token.check()
    val refs = git.branchRefs(remote).byRecency()
    val default = runCatching { git.git("symbolic-ref", "--quiet", "--short", "refs/remotes/$remote/HEAD").removePrefix("$remote/") }.getOrNull()
    return refs to ComposerBranches(refs.associate { it.name to it.updated }, refs.filterNot { it.local }.map { it.name }.toSet(),
        runCatching { git.branch() }.getOrNull(), default)
}
