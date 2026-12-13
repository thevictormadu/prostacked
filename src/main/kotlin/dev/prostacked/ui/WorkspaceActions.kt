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
        val method = JComboBox(arrayOf("squash", "merge", "rebase"))
        if (FormDialog(project, "Merge PR #${snapshot.pr.number}", column(prose("Merge ${snapshot.pr.title}? Repository protections apply. A required merge queue may enqueue the PR instead."), method), "Merge").showAndGet())
            service.guarded("Merging PR") { repo, s, _ -> service.github(repo).merge(repo, s.pr, method.selectedItem as String) }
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
                    if (text.startsWith("Merge pull request")) e.presentation.description = state.mergeActionBlockedReason() ?: description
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
        item("Checkout PR branch…", "Switch the local working tree to this published revision.",
            available = { !it.busy && !it.offline }) { service.withReviewCheckout("Checkout PR branch") { service.message("PR branch checked out.") } }
        item("Request review…", "Choose reviewers on GitHub.", available = {
            !it.busy && !it.offline && it.snapshot?.pr?.state == "open" && !it.snapshot.pr.draft
        }) { anchor()?.let(::requestReview) }
        item("Merge pull request…", "Preview merging this PR or its stack.", available = { it.mergeActionBlockedReason() == null }) { merge() }
        item("Open on GitHub", "View this pull request in your browser.", AllIcons.Vcs.Vendors.Github,
            available = { it.snapshot?.pr?.url?.isNotBlank() == true }) { BrowserUtil.browse(it.pr.url) }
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
        service.change { it.copy(creatingPr = true, reviewDetails = false) }
    }
    fun createStack() = StackWorkspaceActions(service).create()
    fun localStack() {
        if (service.demo) { service.state.stacks.firstOrNull()?.let(service::openStack); return }
        service.task("Reading current local stack", { _ -> service.stackGateway().current() }) { showText(project, "Current local stack", it) }
    }
    fun stackOperation(stack: PrStack, operation: String) = StackWorkspaceActions(service).operation(stack, operation)
    fun publishStack(stack: PrStack) = StackWorkspaceActions(service).push(stack)
    fun mergeStack(stack: PrStack, through: Int) {
        val repo = service.state.repository ?: return
        val method = JComboBox(arrayOf("squash", "merge", "rebase"))
        val index = stack.layers.indexOfFirst { it.pr == through }
        val selected = stack.layers.take(index + 1).filter { it.state != "merged" }
        if (!FormDialog(project, "Merge stack through #$through", column(prose("This merges or queues these PRs into ${stack.base}:\n${selected.joinToString("\n") { "#${it.pr} ${it.branch}" }}\n\nRepository protections apply to every layer."), method), "Merge selected range").showAndGet()) return
        if (service.demo) { service.stackActionUnavailable("Merging is disabled in the demo. No GitHub changes were made."); return }
        val mergeMethod = method.selectedItem as String
        service.stackTask("Merging stack", { token -> service.stackGateway(repo).mergeThrough(stack, through, token, mergeMethod, service::message) }, stack = stack) { service.refresh() }
    }
}
