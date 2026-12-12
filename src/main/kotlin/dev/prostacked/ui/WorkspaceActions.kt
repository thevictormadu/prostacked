package dev.prostacked.ui

import com.intellij.ide.BrowserUtil
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.actionSystem.ex.TooltipDescriptionProvider
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.ui.components.*
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.*

internal class WorkspaceActions(private val service: WorkspaceService) {
    private val project get() = service.project
    private var reviewPopup: com.intellij.openapi.ui.popup.JBPopup? = null
    private val reviewChoices = mutableMapOf<String, ReviewSubmissionChoice>()
    fun publish(ids: Set<String> = emptySet(), includeUnpublished: Boolean = false, anchor: JComponent? = null) {
        if (service.state.busy || service.state.offline) return
        val repository = service.state.repository ?: return
        val account = service.state.account
        val snapshot = service.state.snapshot ?: return
        val candidates = service.drafts().filter { d -> d.state != DraftState.PUBLISHED && when {
            includeUnpublished -> true
            ids.isEmpty() -> d.state == DraftState.READY
            else -> d.id in ids
        } }
        val key = "${repository.root}:${repository.slug}:$account:${snapshot.pr.number}"
        val existingSummary = candidates.firstOrNull { it.kind == DraftKind.REVIEW }
        val remembered = reviewChoices[key]
        val initial = ReviewSubmissionChoice(
            (remembered?.ids?.intersect(candidates.map { it.id }.toSet())
                ?: candidates.filter(::reviewIncludedByDefault).map { it.id }.toSet()) + listOfNotNull(existingSummary?.id),
            existingSummary?.body ?: remembered?.summary.orEmpty(),
            existingSummary?.reviewEvent ?: remembered?.event ?: "COMMENT")
        fun current() = !service.state.busy && !service.state.offline && service.state.repository == repository &&
            service.state.account == account && service.state.snapshot?.pr == snapshot.pr
        reviewPopup?.cancel()
        lateinit var popup: com.intellij.openapi.ui.popup.JBPopup
        val panel = ReviewSubmissionPanel(candidates, initial, snapshot.pr.author.equals(account, true), navigate = { draft ->
            if (current()) {
                popup.cancel()
                val path = draft.anchor?.path ?: snapshot.threads.firstOrNull { it.id == draft.threadId }?.path
                val file = snapshot.files.firstOrNull { it.path == path }
                if (file != null) service.openDiff(file, focus = true) else service.openSummary()
            }
        }, remember = { reviewChoices[key] = it }, submit = { choice ->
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
                selectedDrafts.filter { it.state == DraftState.DRAFT }.forEach { service.save(it.ready()) }
                if (existingSummary == null && (choice.summary.isNotBlank() || choice.event != "COMMENT")) {
                    val draft = service.newDraft(DraftKind.REVIEW, choice.summary.ifBlank { "Approved." })
                        .copy(reviewEvent = choice.event).ready()
                    service.save(draft); selected.add(draft.id)
                }
                if (selected.isEmpty()) "Add a summary or select a comment to submit." else {
                    popup.cancel(); reviewChoices.remove(key)
                    service.guarded("Publishing review") { repo, snap, _ ->
                        PublishService(service.github(repo), service.store).publish(repo, snap.pr, service.state.account, selected)
                    }
                    null
                }
            }
        }, close = { popup.cancel() })
        popup = com.intellij.openapi.ui.popup.JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel.summary)
            .setRequestFocus(true).setFocusable(true).setResizable(true)
            .setCancelOnClickOutside(true).setCancelKeyEnabled(true).createPopup()
        com.intellij.openapi.util.Disposer.register(project, popup)
        reviewPopup = popup
        if (anchor?.isShowing == true) popup.showUnderneathOf(anchor) else popup.showInFocusCenter()
    }
    fun requestReview() {
        val users = JBTextField(); val teams = JBTextField()
        if (FormDialog(project, "Request review", column(JBLabel("GitHub usernames, separated by commas"), users, JBLabel("Team slugs, separated by commas"), teams), "Request review").showAndGet()) {
            fun parse(s: String) = s.split(',').map { it.trim().removePrefix("@") }.filter { it.isNotBlank() }
            service.guarded("Requesting review") { repo, s, _ -> service.github(repo).requestReview(repo, s.pr.number, parse(users.text), parse(teams.text)) }
        }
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
    fun moreActions(): DefaultActionGroup {
        val group = object : DefaultActionGroup("More pull request actions", true), TooltipDescriptionProvider {
            init {
                templatePresentation.icon = AllIcons.Actions.MoreHorizontal
                templatePresentation.description = "Open GitHub, change the PR state, inspect local changes, or create replies from Copilot assessments."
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
                }
                override fun actionPerformed(e: AnActionEvent) {
                    val state = service.state
                    if (visible(state) && available(state)) state.snapshot?.let(run)
                }
            })
        }
        item("Open on GitHub", "View this pull request in your browser.", AllIcons.Vcs.Vendors.Github,
            available = { it.snapshot?.pr?.url?.isNotBlank() == true }) { BrowserUtil.browse(it.pr.url) }
        group.addSeparator()
        item("Mark PR ready for review", "Take the pull request out of draft mode so reviewers can review it.",
            visible = { it.snapshot?.pr?.let { pr -> pr.state == "open" && pr.draft } == true }, available = { !it.busy && !it.offline }) {
            service.guarded("Marking PR ready") { _, s, _ -> service.github().markReady(s.pr) }
        }
        item("Close PR…", "Close the pull request without merging it.", visible = { it.snapshot?.pr?.state == "open" }, available = { !it.busy && !it.offline }) { snapshot ->
            if (confirm(project, "Close PR", "Close PR #${snapshot.pr.number} without merging?", "Close PR"))
                service.guarded("Closing PR") { repo, s, _ -> service.github(repo).state(repo, s.pr.number, false) }
        }
        item("Reopen PR…", "Reopen a previously closed, unmerged pull request.", visible = { it.snapshot?.pr?.state == "closed" }, available = { !it.busy && !it.offline }) { snapshot ->
            if (confirm(project, "Reopen PR", "Reopen PR #${snapshot.pr.number}?", "Reopen PR"))
                service.guarded("Reopening PR") { repo, s, _ -> service.github(repo).state(repo, s.pr.number, true) }
        }
        group.addSeparator()
        item("Show local changes", "Inspect uncommitted edits and untracked files in your current checkout.", AllIcons.Actions.Diff) {
            if (service.demo) showText(project, "Local changes", "Demo mode: no real files were edited.") else service.task("Reading local changes", { _ ->
                val git = service.git(); git.git("diff", "HEAD") + "\n\nUntracked files:\n" + git.git("ls-files", "--others", "--exclude-standard")
            }) { showText(project, "Local changes · not published", it) }
        }
        item("Undo Copilot fix session…", "Restore files changed by the current Copilot fix session. Later manual edits are protected.", available = { !it.busy && !it.offline }) {
            if (confirm(project, "Undo Copilot session", "Restore files changed by this fix session? Undo is refused if you edited those files afterward.", "Undo session")) service.undoFix()
        }
        group.addSeparator()
        item("Draft replies to analyzed threads…", "Preview Copilot's suggested replies and save them as unpublished comments.",
            available = { state -> !state.busy && state.snapshot?.threads?.any { state.assessments[it.id]?.suggestedReply?.isNotBlank() == true } == true }) { snapshot ->
            val selected = snapshot.threads.filter { service.state.assessments[it.id]?.suggestedReply?.isNotBlank() == true }
            if (confirm(project, "Generate unpublished replies", selected.joinToString("\n\n") { "${it.path}\n${service.state.assessments.getValue(it.id).suggestedReply}" }, "Create ${selected.size} drafts"))
                selected.forEach { t -> service.save(service.newDraft(DraftKind.REPLY, service.state.assessments.getValue(t.id).suggestedReply, thread = t, ai = true)) }
        }
        return group
    }
    fun createPr() {
        val repo = service.state.repository ?: return
        if (service.demo) { showText(project, "Create PR", "In a real repository, select the head and base branches, preview the title and description, and create a draft or ready PR."); return }
        service.task("Loading branches", { _ -> service.git(repo).branches() }) { branches ->
            val head = JComboBox(branches.toTypedArray()).apply { selectedItem = service.state.branch }
            val base = JComboBox(branches.toTypedArray()).apply { selectedItem = branches.firstOrNull { it == "main" } ?: branches.firstOrNull() }
            val title = JBTextField(); val body = prose("", true).apply { rows = 10; columns = 70 }; val draft = JCheckBox("Create as draft PR", true)
            val form = column(row(JBLabel("Head"), head, JBLabel("Base"), base), JBLabel("Title"), title, JBLabel("Description"), JBScrollPane(body), draft,
                prose("This pushes the selected head branch to ${repo.remote} and creates a PR."))
            if (FormDialog(project, "Create pull request", form, "Push branch and create PR").showAndGet()) {
                if (title.text.isBlank() || head.selectedItem == base.selectedItem) { service.message("Enter a title and choose different head/base branches."); return@task }
                service.task("Creating PR", { token ->
                    service.git(repo).exclusive {
                        service.runner.run(repo.root, listOf("git", "push", repo.remote, "refs/heads/${head.selectedItem}:refs/heads/${head.selectedItem}"), cancellation = token).checked("Push branch")
                        service.github(repo).createPull(repo, head.selectedItem as String, base.selectedItem as String, title.text, body.text, draft.isSelected)
                    }
                }) { service.refresh() }
            }
        }
    }
    fun createStack() {
        val repo = service.state.repository ?: return
        if (service.demo) { stackForm(listOf("main", "feature/database", "feature/auth-api", "feature/signup")); return }
        service.task("Loading local branches", { _ -> service.git(repo).branches() }, ::stackForm)
    }
    private fun stackForm(branches: List<String>) {
        val repo = service.state.repository ?: return
        val base = JComboBox(branches.toTypedArray()).apply { selectedItem = branches.firstOrNull { it == "main" } ?: branches.firstOrNull() }
        val available = JBList<String>(*branches.toTypedArray())
        val order = DefaultListModel<String>(); val chosen = JBList(order)
        fun move(delta: Int) { val i = chosen.selectedIndex; if (i >= 0 && i + delta in 0 until order.size()) { val value = order.remove(i); order.add(i + delta, value); chosen.selectedIndex = i + delta } }
        val form = JPanel(BorderLayout()).apply {
            preferredSize = Dimension(820, 500)
            add(column(row(JBLabel("Trunk"), base), prose("Select existing branches, then arrange the dependency order. The first layer is closest to the trunk. This creates a local stack only.")), BorderLayout.NORTH)
            add(JSplitPane(JSplitPane.HORIZONTAL_SPLIT, JBScrollPane(available), JBScrollPane(chosen)).apply { resizeWeight = 0.5 })
            add(row(button("Add selected →") { available.selectedValuesList.filter { it != base.selectedItem && !order.contains(it) }.forEach(order::addElement) },
                button("Remove") { chosen.selectedValuesList.forEach(order::removeElement) }, button("Up") { move(-1) }, button("Down") { move(1) },
                button("Preview commits") {
                    val layers = order.elements().toList()
                    if (service.demo) showText(project, "Stack preview", (listOf(base.selectedItem as String) + layers).joinToString(" → "))
                    else service.task("Previewing stack", { _ ->
                        service.git(repo).validateStack(base.selectedItem as String, layers)
                        (listOf(base.selectedItem as String) + layers).zipWithNext().joinToString("\n\n") { (a,b) -> "$a → $b\n${service.git(repo).git("log", "--oneline", "$a..$b")}\n${service.git(repo).git("diff", "--stat", "$a...$b")}" }
                    }) { showText(project, "Stack preview", it) }
                }), BorderLayout.SOUTH)
        }
        if (FormDialog(project, "Create stack from branches", form, "Create local stack").showAndGet()) {
            val layers = order.elements().toList()
            if (service.demo) { service.message("Demo stack selection: ${layers.joinToString(" → ")}. No branches were changed."); return }
            if (layers.any { name -> service.state.stacks.any { stack -> stack.layers.any { it.branch == name } } }) { service.message("A selected branch already belongs to a stack."); return }
            val stack = PrStack(null, base.selectedItem as String, layers.map { StackLayer(it, null) })
            FileDocumentManager.getInstance().saveAllDocuments()
            service.task("Creating local stack", { token -> service.stackGateway(repo).create(stack.base, layers, token); service.git(repo).branch() }) { branch ->
                service.rememberStack(stack, branch); service.openStack(stack)
            }
        }
    }
    fun localStack() {
        if (service.demo) { service.state.stacks.firstOrNull()?.let(service::openStack); return }
        service.task("Reading current local stack", { _ -> service.stackGateway().current() }) { showText(project, "Current local stack", it) }
    }
    fun stackOperation(stack: PrStack, operation: String) {
        if (service.demo) { service.message("Demo: $operation would operate on the selected stack."); return }
        val repo = service.state.repository ?: return
        if (service.state.branch !in stack.layers.map { it.branch }) { service.message("Check out a layer of this stack before running $operation."); return }
        if (operation in setOf("sync", "abort", "push", "rebase") && !confirm(project, "${operation.replaceFirstChar { it.uppercase() }} stack",
            "${stack.layers.joinToString("\n") { it.branch }}\n\n" + when(operation) {
                "sync" -> "Fetch, rebase, and push this stack to GitHub. Local branches will not be pruned."
                "abort" -> "Abort the in-progress stack rebase and restore its recorded branch states."
                "push" -> "Push branch updates using the native stack CLI's protected atomic push. This does not create PRs."
                else -> "Rebase stack branches locally. Conflicts pause for resolution in Rider. This does not push."
            }, operation.replaceFirstChar { it.uppercase() })) return
        FileDocumentManager.getInstance().saveAllDocuments()
        service.task("Stack $operation", { token ->
            check(service.git(repo).branch() in stack.layers.map { it.branch }) { "Checkout changed." }
            service.stackGateway(repo).operation(operation, token, service::message)
        }) { output -> showText(project, "Stack $operation result", output); service.refresh() }
    }
    fun publishStack(stack: PrStack) {
        val repo = service.state.repository ?: return
        if (service.demo) { showText(project, "Create/update stack PRs", "Each layer gets an editable title, description, and draft toggle. Publication pushes the branches and links their PRs as a native GitHub stack."); return }
        val titles = stack.layers.map { layer -> JBTextField(layer.title.ifBlank { layer.branch.substringAfterLast('/').replace('-', ' ') }) }
        val bodies = stack.layers.map { prose("", true).apply { rows = 4; columns = 60 } }
        val drafts = stack.layers.map { JCheckBox("Draft", true) }
        val rows = stack.layers.mapIndexed { i, layer -> column(JBLabel("${i+1}. ${layer.branch} → ${if (i == 0) stack.base else stack.layers[i-1].branch}"), titles[i], JBScrollPane(bodies[i]), drafts[i]) }
        val form = JBScrollPane(column(prose("Push the stack, create missing PRs, and link them on GitHub. Existing PR titles/descriptions remain unchanged."), *rows.toTypedArray())).apply { preferredSize = Dimension(760, 600) }
        if (!FormDialog(project, "Publish stack PRs", form, "Push and publish PRs").showAndGet()) return
        if (titles.any { it.text.isBlank() }) { service.message("Every PR needs a title."); return }
        service.task("Publishing stack PRs", { token ->
            check(service.git(repo).branch() in stack.layers.map { it.branch }) { "Check out a layer of this stack first." }
            service.stackGateway(repo).operation("push", token)
            service.git(repo).exclusive {
                val api = service.github(repo)
                val existing = api.pulls(repo)
                val numbers = stack.layers.mapIndexed { i, layer ->
                    token.check()
                    val base = if (i == 0) stack.base else stack.layers[i-1].branch
                    val old = existing.firstOrNull { it.head == layer.branch && it.headRepository == repo.slug }
                    if (old != null) { check(old.base == base) { "#${old.number} targets ${old.base}, expected $base. Update its base before linking." }; old.number }
                    else api.createPull(repo, layer.branch, base, titles[i].text, bodies[i].text, drafts[i].isSelected).number
                }
                if (stack.number == null) service.stackGateway(repo).link(numbers)
                else api.api("repos/${repo.slug}/stacks/${stack.number}/add", "POST", objectOf("pull_requests" to numbers))
            }
        }) { service.refresh() }
    }
    fun mergeStack(stack: PrStack, through: Int) {
        val repo = service.state.repository ?: return
        val method = JComboBox(arrayOf("squash", "merge", "rebase"))
        val index = stack.layers.indexOfFirst { it.pr == through }
        val selected = stack.layers.take(index + 1).filter { it.state != "merged" }
        if (!FormDialog(project, "Merge stack through #$through", column(prose("This merges or queues these PRs into ${stack.base}:\n${selected.joinToString("\n") { "#${it.pr} ${it.branch}" }}\n\nRepository protections apply to every layer."), method), "Merge selected range").showAndGet()) return
        if (service.demo) { service.message("Demo: merge is disabled."); return }
        service.task("Merging stack", { token -> service.stackGateway(repo).mergeThrough(stack, through, token, method.selectedItem as String) }) { service.refresh() }
    }
}
