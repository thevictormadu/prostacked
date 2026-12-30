package dev.prostacked.ui

import com.intellij.ide.BrowserUtil
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.ui.components.*
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.*

internal class WorkspaceActions(private val service: WorkspaceService) {
    private val project get() = service.project
    private var reviewPopup: com.intellij.openapi.ui.popup.JBPopup? = null
    private var reviewerPopup: com.intellij.openapi.ui.popup.JBPopup? = null
    fun publish(anchor: JComponent? = null) {
        if (service.state.busy || service.state.offline) return
        val repository = service.state.repository ?: return
        val account = service.state.account
        val snapshot = service.state.snapshot ?: return
        val originalDrafts = service.drafts()
        val candidates = originalDrafts.filter { it.state != DraftState.PUBLISHED }.map { draft ->
            if (needsReviewRecheck(draft, snapshot)) draft.copy(state = DraftState.NEEDS_RECHECK) else draft
        }
        val key = service.session()
        val existingSummary = candidates.firstOrNull { it.kind == DraftKind.REVIEW }
        val saved = service.progress.get(key)
        val remembered = saved.choice(candidates, snapshot.pr.headSha)
        val useStoredReview = reviewSummaryLocked(existingSummary) || saved.head.isEmpty()
        val initial = ReviewSubmissionChoice(remembered.ids + listOfNotNull(existingSummary?.id),
            if (useStoredReview) existingSummary?.body ?: remembered.summary else remembered.summary,
            if (useStoredReview) existingSummary?.reviewEvent ?: remembered.event else remembered.event)
        fun current() = !service.state.busy && !service.state.offline && service.state.repository == repository &&
            service.state.account == account && service.state.snapshot?.pr == snapshot.pr
        reviewPopup?.cancel()
        lateinit var popup: com.intellij.openapi.ui.popup.JBPopup
        val panel = ReviewSubmissionPanel(candidates, initial, snapshot.pr.author.equals(account, true), navigate = { draft ->
            if (current()) {
                popup.cancel()
                service.navigateDraft(draft)
            }
        }, remember = { choice -> service.progress.update(key) { it.remember(choice, candidates, snapshot.pr.headSha) } }, submit = { choice ->
            val selectedDrafts = candidates.filter { it.id in choice.ids }
            val problem = when {
                !current() || selectedDrafts.any { candidate -> service.drafts().none { it == candidate } } ->
                    "The PR or its comments changed. Close and reopen Submit review to see the latest version."
                selectedDrafts.any { it.state == DraftState.NEEDS_RECHECK || it.anchor?.commit?.let { sha -> sha != snapshot.pr.headSha } == true } ->
                    "Some selected comments refer to an older revision. Open them to recheck their locations."
                selectedDrafts.any { it.body.isBlank() } -> "Edit or remove empty comments before submitting."
                selectedDrafts.count { it.kind == DraftKind.REVIEW } > 1 -> "Keep one review summary before submitting."
                snapshot.pr.author.equals(account, true) && choice.event != "COMMENT" -> "You can only leave a comment review on your own PR."
                service.demo -> "Demo mode: submission is disabled. Your comments remain private."
                else -> null
            }
            if (problem != null) problem else {
                val selected = selectedDrafts.map { it.id }.toMutableSet()
                val expected = selectedDrafts.associateBy { it.id }.toMutableMap()
                fun prepare(draft: ReviewDraft) {
                    service.save(draft)
                    expected[draft.id] = draft
                }
                selectedDrafts.filter { it.state == DraftState.DRAFT && it.kind != DraftKind.REVIEW }.forEach { prepare(it.ready()) }
                if (existingSummary != null && !reviewSummaryLocked(existingSummary)) prepare(updatedReviewSummary(existingSummary, choice))
                if (existingSummary == null && (choice.summary.isNotBlank() || choice.event != "COMMENT")) {
                    val draft = service.newDraft(DraftKind.REVIEW, choice.summary.ifBlank { "Approved." })
                        .copy(reviewEvent = choice.event).ready()
                    prepare(draft); selected.add(draft.id)
                }
                if (selected.isEmpty()) "Add a summary or select a comment to submit." else {
                    popup.cancel()
                    service.guarded("Publishing review") { repo, snap, _ ->
                        PublishService(service.github(repo), service.store).publish(repo, snap.pr, account, selected, expected.values)
                        service.clearSubmittedProgress(key, selected)
                    }
                    null
                }
            }
        }, close = { popup.cancel() }, deleteDraft = { draft ->
            val expected = originalDrafts.firstOrNull { it.id == draft.id }
            when {
                !current() -> "The PR changed or an operation is running. Reopen Submit review before deleting this draft."
                expected == null || service.drafts().none { it == expected } ->
                    "This draft changed. Reopen Submit review to see its latest version before deleting it."
                else -> { service.remove(expected); null }
            }
        })
        popup = com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel.summary)
            .setRequestFocus(true).setFocusable(true).setResizable(true)
            .setCancelOnClickOutside(true).setCancelKeyEnabled(true).createPopup()
        com.intellij.openapi.util.Disposer.register(project, popup)
        reviewPopup = popup
        if (anchor?.isShowing == true) popup.showUnderneathOf(anchor) else popup.showInFocusCenter()
    }
    fun changeBase() {
        val repo = service.state.repository ?: return
        val pr = service.state.snapshot?.pr ?: return
        val account = service.state.account
        fun current() = !project.isDisposed && !service.state.busy && !service.state.offline && !service.demo &&
            service.state.repository == repo && service.state.account == account && service.state.snapshot?.pr == pr && pr.state == "open"
        if (!current()) return
        service.task("Loading base branches", { _ -> service.github(repo).branches(repo) }) { remote ->
            if (!current()) return@task
            val choices = remote.branches.filter { it.name != pr.base && (pr.headRepository != repo.slug || it.name != pr.head) }
            if (choices.isEmpty()) { service.message("No other base branches are available."); return@task }
            val updated = choices.associate { it.name to it.updated }
            val picker = SearchableBranchComboBox(choices.map { it.name }) { branchSecondaryText(it, updated[it] ?: 0, remote.default, "default") }
            picker.accessibleContext.accessibleName = "New base branch"
            val panel = OperationDialogPanel("Choose the branch this pull request should merge into.",
                facts = listOf("Pull request" to "#${pr.number} · ${pr.title}", "Current base" to pr.base),
                choice = "New base" to picker)
            fun updateCommand() = panel.updateCommand(listOf("gh", "pr", "edit", pr.number.toString(), "--repo", repo.slug, "--base", picker.selectedItem as String))
            picker.addActionListener { updateCommand() }; updateCommand()
            val baseDialog = object : com.intellij.openapi.ui.DialogWrapper(project) {
                init { title = "Change PR base"; setOKButtonText("Change base"); init() }
                override fun createCenterPanel(): JComponent = standardDialogPanel(panel)
                override fun getPreferredFocusedComponent(): JComponent = picker
            }
            val accepted = try { baseDialog.showAndGet() } finally { picker.hidePopup() }
            if (!accepted || !current()) return@task
            val base = picker.selectedItem as String
            service.guarded("Changing PR base") { repository, snapshot, _ ->
                check(snapshot.pr == pr) { "The pull request changed. Reopen Change base." }
                val api = service.github(repository)
                val latest = api.pull(repository, pr.number)
                check(latest.state == "open" && latest.base == pr.base) { "The PR base or state changed. Refresh and try again." }
                api.changePullBase(repository, pr.number, base)
            }
        }
    }
    fun postPullRequest() {
        val state = service.state
        if (state.busy || state.offline || state.snapshot?.pr?.let { it.state == "open" && it.draft } != true) return
        service.guarded("Marking PR ready") { _, snapshot, _ -> service.github().markReady(snapshot.pr) }
    }
    fun requestReview(anchor: JComponent) {
        val repository = service.state.repository ?: return
        val pr = service.state.snapshot?.pr ?: return
        val account = service.state.account
        fun current() = !project.isDisposed && !service.state.busy && !service.state.offline &&
            service.state.repository == repository && service.state.account == account &&
            service.state.snapshot?.pr?.let { it.number == pr.number && it.state == "open" && !it.draft } == true
        if (!current()) return
        reviewerPopup?.cancel()
        lateinit var popup: com.intellij.openapi.ui.popup.JBPopup
        lateinit var panel: ReviewerPickerPanel
        var loading: kotlinx.coroutines.Job? = null
        fun load(force: Boolean = false) {
            loading?.cancel()
            val cached = service.cachedReviewers(repository, pr)
            if (cached != null) panel.loaded(Result.success(cached)) else panel.loading()
            if (!force && service.reviewersFresh(repository, pr)) return
            if (force) service.clearPickerCaches()
            if (cached != null) panel.refreshing()
            loading = service.loadReviewers(repository, pr) { result ->
                if (!popup.isDisposed && current()) panel.loaded(result)
            }
        }
        panel = ReviewerPickerPanel(repository.owner, choose = { option ->
            if (current() && !option.requested) {
                popup.cancel()
                service.guarded("Requesting review") { repo, snapshot, _ ->
                    service.github(repo).requestReview(repo, snapshot.pr.number,
                        if (option.team) emptyList() else listOf(option.login),
                        if (option.team) listOf(option.login) else emptyList())
                }
            }
        }, retry = { load(true) })
        popup = com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel.search.textEditor)
            .setRequestFocus(true).setFocusable(true).setCancelOnClickOutside(true).setCancelKeyEnabled(true).createPopup()
        reviewerPopup = popup
        com.intellij.openapi.util.Disposer.register(project, popup)
        val unsubscribe = service.listen { if (!current()) popup.cancel() }
        com.intellij.openapi.util.Disposer.register(popup, com.intellij.openapi.Disposable { loading?.cancel(); unsubscribe() })
        popup.showUnderneathOf(anchor)
        load()
    }
    fun merge() {
        service.state.mergeActionBlockedReason()?.let { service.message(it); return }
        val snapshot = service.state.snapshot ?: return
        val stack = service.state.stacks.firstOrNull { it.layers.any { l -> l.pr == snapshot.pr.number } }
        if (stack != null) { mergeStack(stack, snapshot.pr.number); return }
        val pr = snapshot.pr
        previewMerge(pr.number, null, listOf(StackLayer(pr.head, pr.number, pr.state)), pr.base)
    }

    private fun previewMerge(number: Int, stack: PrStack?, layers: List<StackLayer>, base: String) {
        val before = service.state
        val repo = before.repository ?: return
        if (before.busy || before.offline) return
        if (service.demo) {
            service.stackActionUnavailable("Merging is disabled in the demo. No GitHub changes were made.")
            return
        }
        val git = service.git(repo)
        val cleanup = MergePruning(repo, git, service.github(repo))
        fun current(): Boolean {
            val now = service.state
            return now.repository == repo && now.account == before.account && !now.busy && !now.offline &&
                now.branch == before.branch && now.snapshot?.pr == before.snapshot?.pr &&
                now.stack == before.stack && now.stacks == before.stacks
        }
        service.task("Checking local branches", { token ->
            val plan = runCatching { cleanup.preview(layers, base, token) }
            token.check()
            val unpushed = runCatching { PublishedHistory(git, repo.remote, base).unpushed(layers.map { it.branch }) }.getOrDefault(emptyList())
            token.check()
            plan.getOrElse { MergePrunePlan(StackPrunePreview(blocker = "Could not verify local branches for cleanup.")) } to unpushed
        }) { (plan, unpushed) ->
            if (!current()) return@task
            val pr = before.snapshot?.pr
            val method = JComboBox(arrayOf("squash", "merge", "rebase"))
            val pruning = StackPruneControl(plan.preview, single = stack == null,
                switchTo = plan.base.takeIf { plan.switchFrom != null }, skipped = plan.skipped)
            val text = stack?.let { stackMergeText(it, number, layers.size, number == lastUnmergedLayer(it, before.stackDetails)?.pr) }
            val intent = text?.intent ?: "Merge this pull request into its base branch."
            val facts = if (stack == null) {
                requireNotNull(pr)
                listOf("Pull request" to "#$number · ${pr.title}", "From" to pr.head, "Into" to base)
            } else listOf("Repository" to repo.slug, "Through" to "PR #$number")
            val panel = OperationDialogPanel("$intent Repository protections apply. " +
                (if (stack == null) "" else "Either every PR here merges or none do. If $base uses a merge queue, they join the queue instead. ") +
                "Queued PRs keep their local branches.",
                facts, stack, layers.map { it.branch }, "Merge method" to method, service = service, cleanup = pruning, warning = unpushedMergeNote(unpushed))
            fun updateCommand() = panel.updateCommand(if (stack == null)
                listOf("gh", "pr", "merge", number.toString(), "--repo", repo.slug, "--${method.selectedItem}",
                    "--match-head-commit", requireNotNull(pr).headSha)
                else listOf("gh", "stack", "merge", number.toString(), "--merge-method", method.selectedItem.toString(), "--yes"))
            method.addActionListener { updateCommand() }
            updateCommand()
            val title = text?.title ?: "Merge PR #$number"
            val action = text?.action ?: "Merge pull request"
            if (!FormDialog(project, title, panel, action).showAndGet()) return@task
            if (!current()) {
                service.message("The checkout or review changed. Reopen the merge preview.")
                return@task
            }
            val mergeMethod = method.selectedItem as String
            val prune = pruning.selected
            if (prune) {
                if (!service.checkoutAvailable()) return@task
                saveWorkspaceDocuments()
            }
            fun finish(token: Cancellation) {
                if (!prune) return
                // A successful merge must not be reported as failed if the local cleanup cannot run.
                val lines = runCatching {
                    if (stack == null) cleanup.finish(plan, token) // guarded already holds the checkout lock
                    else git.exclusive { cleanup.finish(plan, token) }
                }.getOrElse { listOf("Skipped cleanup. ${it.message}") }
                service.reportMergeCleanup(lines)
            }
            if (stack == null) {
                service.guarded("Merging PR") { target, snapshot, token ->
                    service.github(target).merge(target, snapshot.pr, mergeMethod)
                    finish(token)
                }
            } else {
                service.stackTask("Merging stack", { token ->
                    service.stackGateway(repo).mergeThrough(stack, number, token, mergeMethod, service::message)
                        .also { finish(token) }
                }, stack = stack) { service.refresh() }
            }
        }
    }
    fun moreActions(anchor: () -> JComponent?): DefaultActionGroup {
        val group = object : DefaultActionGroup("More pull request actions", true), TooltipDescriptionProvider {
            init {
                templatePresentation.icon = AllIcons.Actions.MoreHorizontal
                templatePresentation.description = "Open this pull request on GitHub or close it."
            }
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = service.state.snapshot != null }
        }
        fun item(text: String, description: String, icon: Icon? = null,
                 visible: (WorkspaceState) -> Boolean = { true }, available: (WorkspaceState) -> Boolean = { !it.busy },
                 run: (ReviewSnapshot) -> Unit) {
            group.add(object : DumbAwareAction(text, description, icon), TooltipDescriptionProvider {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    val state = service.state
                    e.presentation.isVisible = state.snapshot != null && visible(state)
                    e.presentation.isEnabled = state.snapshot != null && available(state)
                    if (text.startsWith("Merge PR")) state.mergeActionBlockedReason().let { reason ->
                        e.presentation.description = reason ?: description
                        e.presentation.text = mergeMenuText(reason)
                    }
                }
                override fun actionPerformed(e: AnActionEvent) {
                    val state = service.state
                    if (visible(state) && available(state)) state.snapshot?.let(run)
                }
            })
        }
        item("Mark PR ready for review", "Mark this draft pull request ready for review on GitHub.",
            visible = { it.snapshot?.pr?.let { pr -> pr.draft && pr.state == "open" } == true },
            available = { !it.busy && !it.offline }) { postPullRequest() }
        item(MenuText.CHECKOUT, "Switch the local working tree to this published revision.", MenuIcons.Checkout,
            available = { !it.busy && !it.offline }) { service.withReviewCheckout("Check out branch") { service.message("PR branch checked out.") } }
        item("Request review…", "Choose reviewers on GitHub.", available = {
            !it.busy && !it.offline && it.snapshot?.pr?.state == "open" && !it.snapshot.pr.draft
        }) { anchor()?.let(::requestReview) }
        item("Merge PR…", "Preview merging this PR or its stack.", available = { it.mergeActionBlockedReason() == null }) { merge() }
        item(MenuText.GITHUB, "View this pull request in your browser.", MenuIcons.GitHub,
            available = { it.snapshot?.pr?.url?.isNotBlank() == true }) { BrowserUtil.browse(it.pr.url) }
        item(MenuText.COPY_PR, "Copy this pull request's URL to the clipboard.", MenuIcons.Copy,
            available = { it.snapshot?.pr?.url?.isNotBlank() == true }) {
            com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(java.awt.datatransfer.StringSelection(it.pr.url))
        }
        group.addSeparator()
        item("Close PR…", "Close the pull request without merging it.", available = { !it.busy && !it.offline && it.snapshot?.pr?.state == "open" }) { snapshot ->
            val repository = service.state.repository
            val account = service.state.account
            fun current(): Boolean = service.state.let {
                !it.busy && !it.offline && it.repository == repository && it.account == account &&
                    it.snapshot?.pr?.number == snapshot.pr.number && it.snapshot.pr.state == "open"
            }
            SwingUtilities.invokeLater {
                val owner = anchor() ?: return@invokeLater
                if (current()) showCommentConfirmation(owner, "Close Pull Request",
                    "Close PR #${snapshot.pr.number} without merging?", "Close PR") {
                    if (current()) service.guarded("Closing PR") { repo, s, _ ->
                        service.github(repo).state(repo, s.pr.number, false)
                    }
                }
            }
        }
        return group
    }
    fun createPr() {
        if (service.state.repository == null || service.state.busy || service.state.offline) return
        service.tabs?.openCreation()
    }
    fun createStack() { service.tabs?.openStackCreation() }
    fun openStackFromGitHub() {
        val repo = service.state.repository ?: return
        if (service.state.busy || service.state.offline || service.demo) return
        service.task("Finding GitHub stacks", { _ -> service.stackGateway(repo).remote() }) { stacks ->
            if (service.state.repository != repo) return@task
            if (stacks.isEmpty()) { service.message("No stacks found on GitHub for ${repo.slug}."); return@task }
            val choices = JComboBox(stacks.toTypedArray()).apply {
                setRenderer { list, value, index, selected, focus ->
                    DefaultListCellRenderer().getListCellRendererComponent(list,
                        value?.let { "Stack #${it.number} · ${it.layers.lastOrNull()?.branch}" }, index, selected, focus)
                }
            }
            val panel = OperationDialogPanel(
                "Fetch the stack branches and check out its top layer. Your working tree must be clean.",
                listOf("Repository" to repo.slug), choice = "Stack" to choices)
            fun updateCommand() { (choices.selectedItem as? PrStack)?.layers?.lastOrNull()?.let {
                panel.updateCommand(listOf("gh", "stack", "checkout", it.branch))
            } }
            choices.addActionListener { updateCommand() }; updateCommand()
            if (!FormDialog(project, "Open stack from GitHub", panel, "Open stack").showAndGet()) return@task
            val stack = choices.selectedItem as? PrStack ?: return@task
            if (service.state.repository != repo || service.state.busy) return@task
            saveWorkspaceDocuments()
            service.stackTask("Opening stack from GitHub", { token ->
                service.stackGateway(repo).checkout(stack.layers.last(), token)
                service.git(repo).branch()
            }, stack = stack) { branch -> service.rememberStack(stack, branch); service.openStack(stack) }
        }
    }
    fun modifyStack(stack: PrStack) {
        val repo = service.state.repository ?: return
        if (service.state.busy || service.state.offline || service.demo) return
        val backend = StackModification(repo, service.runner)
        service.task("Loading stack editor", { _ -> backend.snapshot(stack) }) { snapshot ->
            if (service.state.repository != repo) return@task
            var editorDialog: com.intellij.openapi.ui.DialogWrapper? = null
            val panel = StackModifyPanel(snapshot, backend) { enabled -> editorDialog?.setOKActionEnabled(enabled) }
            val dialog = object : com.intellij.openapi.ui.DialogWrapper(project) {
                init { title = "Modify stack"; setOKButtonText("Apply changes"); init(); setOKActionEnabled(false) }
                override fun createCenterPanel(): JComponent = standardDialogPanel(panel)
            }
            editorDialog = dialog
            val accepted = try { dialog.showAndGet() } finally { panel.close() }
            if (!accepted || service.state.repository != repo || service.state.busy) return@task
            saveWorkspaceDocuments()
            service.stackTask("Modifying stack", { token -> backend.apply(snapshot, panel.plan, token, service::message) }, stack, needsStackCli = false) { updated ->
                service.rememberStack(updated, service.git(repo).branch()); service.openStack(updated)
            }
        }
    }
    fun restoreRemoteStack(stack: PrStack) {
        fun available(): Boolean {
            val reason = stackRestoreBlocker(service.state, service.demo, stack) ?: return true
            com.intellij.openapi.ui.Messages.showInfoMessage(project, reason, "Repair stack")
            return false
        }
        if (!available()) return
        val repo = service.state.repository ?: return
        saveWorkspaceDocuments()
        val details = service.state.stackDetails?.takeIf { it.stack == stack }
        val known = stack.copy(layers = stack.layers.map { layer ->
            details?.layers?.firstOrNull { it.layer.branch == layer.branch }?.layer ?: layer
        })
        service.task("Comparing local and remote stack layers", { token -> restorePlan(repo, known, token) }) { plan ->
            if (service.state.repository == repo && available()) confirmRestore(repo, stack, plan, ::available) { local, _ ->
                val restored = plan.stack.copy(locallyModified = local)
                service.rememberStack(restored, plan.checkout)
                service.openStack(restored, plan.checkout)
            }
        }
    }

    /** Merged layers change what has to be compared, so read their state from GitHub first. */
    private fun restorePlan(repo: Repository, stack: PrStack, token: Cancellation): StackRestorePlan {
        val layers = StackDetailsLoader(repo, service.runner, token).load(stack).layers.map { it.layer }
        return StackModification(repo, service.runner).previewRestore(stack.copy(layers = layers), token)
    }

    /** [done] receives whether the stack still has to be pushed, and whether any published branch was rewritten. */
    private fun confirmRestore(repo: Repository, stack: PrStack, plan: StackRestorePlan, available: () -> Boolean, done: (Boolean, Boolean) -> Unit) {
        val backend = StackModification(repo, service.runner)
        if (!StackRestoreDialog(project, plan).showAndGet()) return
        if (service.state.repository != repo || !available()) return
        saveWorkspaceDocuments()
        service.stackTask(if (plan.update) "Updating stack from GitHub" else "Repairing stack", { token -> backend.restoreRemote(plan, token) },
            stack, needsStackCli = false) { changed ->
            if (service.state.repository != repo) return@stackTask
            if (changed.isEmpty()) { done(false, false); return@stackTask }
            val push = confirm(project, if (plan.update) "Push updated stack?" else "Push repaired stack?",
                "${if (plan.update) "Your local layers are up to date" else "Local repair succeeded"}. Backups are under ${plan.backup}/.\n\n" +
                    "Force-push these rewritten branches to ${repo.remote} with explicit leases? " +
                    "This replaces published history and can affect collaborators.\n\n" + changed.keys.joinToString("\n"),
                if (plan.update) "Push updated stack" else "Push repaired stack")
            if (service.state.repository != repo) return@stackTask
            if (!push) { done(true, true); return@stackTask }
            service.rememberStack(plan.stack.copy(locallyModified = true), plan.checkout)
            service.stackTask(if (plan.update) "Pushing updated stack" else "Pushing repaired stack", { token -> backend.pushRepair(plan, changed, token) },
                stack, needsStackCli = false) { if (service.state.repository == repo) done(false, true) }
        }
    }

    /** A checkout found that GitHub rewrote the branch. Update its whole stack when it has one, otherwise just the branch. */
    fun updateRewrittenBranch(pr: PullRequest, change: RewrittenBranchException, retry: () -> Unit) {
        val repo = service.state.repository ?: return
        fun available() = service.state.repository == repo && !service.state.busy && !service.state.offline
        if (!available()) return
        val stack = service.state.stacks.firstOrNull { stack -> !stack.locallyModified && stack.layers.any { it.pr == pr.number } }
        service.task("Comparing ${change.branch} with GitHub", { token ->
            // Without local stack tracking there is no stack to update, only this branch.
            stack?.let { runCatching { restorePlan(repo, it, token) }.onFailure { token.check() }.getOrNull() }
                ?.takeIf { plan -> plan.layers.any { it.name == change.branch && it.local != it.remote } }
        }) { plan ->
            if (!available()) return@task
            if (stack != null && plan != null) confirmRestore(repo, stack, plan, ::available) { local, rewritten ->
                service.rememberStack(plan.stack.copy(locallyModified = local), plan.checkout)
                // Rewritten layers have new commits, so this review has to reload before it can be checked out.
                if (rewritten) service.refresh() else retry()
            } else if (change.unpushed) com.intellij.openapi.ui.Messages.showWarningDialog(project, change.message.orEmpty(), "Checkout blocked")
            else if (confirm(project, "Update ${change.branch}?", "${change.message}\n\nEverything on it was already published. Replace it with GitHub's version? " +
                    "The old tip is saved under refs/prostacked/restore/.", "Update and check out") && available()) {
                saveWorkspaceDocuments()
                service.task("Updating ${change.branch}", { _ -> service.git(repo).replaceWithPublished(change, repo.remote) }) { retry() }
            }
        }
    }
    fun restoreStackModification() {
        val repo = service.state.repository ?: return
        if (!confirm(project, "Restore interrupted modification", "Restore the stack's original branches and local tracking from the saved recovery data?", "Restore stack")) return
        service.stackTask("Restoring stack modification", { _ -> StackModification(repo, service.runner).restoreInterrupted() }, needsStackCli = false) { service.refresh() }
    }
    fun createStackFromPull(pr: PullRequest, parent: PullRequest) {
        val repo = service.state.repository ?: return
        if (service.state.busy || service.state.offline || service.demo) return
        if (!canSuggestStack(repo.slug, pr, parent, service.state.stacks)) return
        service.task("Finding dependent pull requests", { token ->
            val current = service.github(repo).pull(repo, pr.number)
            stackPullChain(repo.slug, current) { pull -> token.check(); service.github(repo).pullForBranch(repo, pull.base, pull.number) }
        }) { chain ->
            if (service.state.repository != repo || service.state.snapshot?.pr?.number != pr.number) return@task
            if (chain.any { pull -> service.state.stacks.any { stack -> stack.layers.any { it.pr == pull.number } } }) {
                service.message("One of these pull requests already belongs to a stack. Open that stack to modify it."); return@task
            }
            val preview = PrStack(null, chain.first().base, chain.map { StackLayer(it.head, it.number, it.state, it.title) })
            if (!FormDialog(project, "Create stack from pull requests", OperationDialogPanel(
                    "Group these dependent pull requests into a stack on GitHub. Their branches and commits stay unchanged.",
                    stack = preview, affected = preview.layers.map { it.branch },
                    command = listOf("gh", "api", "repos/${repo.slug}/stacks", "--method", "POST") +
                        chain.flatMap { listOf("-F", "pull_requests[]=${it.number}") }, service = service), "Create stack").showAndGet()) return@task
            if (service.state.repository != repo || service.state.busy) return@task
            service.stackTask("Creating stack from pull requests", { _ ->
                service.message(displayStackCommand(listOf("gh", "api", "repos/${repo.slug}/stacks", "-X", "POST") +
                    chain.flatMap { listOf("-F", "pull_requests[]=${it.number}") }))
                service.stackGateway(repo).link(chain.map { it.number })
            }, stack = preview, needsStackCli = false) { stack ->
                service.rememberStack(stack, service.state.branch); service.openStack(stack)
            }
        }
    }
    fun localStack() {
        if (service.demo) { service.state.stacks.firstOrNull()?.let(service::openStack); return }
        service.read("Reading current local stack", { _ -> service.stackGateway().current() }) { showText(project, "Current local stack", it) }
    }
    fun stackOperation(stack: PrStack, operation: String) = StackWorkspaceActions(service).operation(stack, operation)
    fun publishStack(stack: PrStack) = StackWorkspaceActions(service).push(stack)
    fun mergeStack(stack: PrStack, through: Int) {
        val index = stack.layers.indexOfFirst { it.pr == through }
        if (index < 0) return
        // The open stack view may know about merges the stack list has not picked up yet.
        val merged = service.state.stackDetails?.takeIf { it.stack == stack }?.layers.orEmpty()
            .filter { it.layer.state == "merged" }.map { it.layer.branch }.toSet()
        val selected = stack.layers.take(index + 1).filter { it.state != "merged" && it.branch !in merged }
        previewMerge(through, stack, selected, stack.base)
    }
}
