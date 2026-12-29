package dev.prostacked.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.JBLabel
import com.intellij.ui.content.*
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.CardLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

// Only repository-level data crosses tab boundaries. A task always finishes on
// the service that started it, even if another tab has since become active.
internal fun WorkspaceState.tabInitialState() = WorkspaceState(repository, account, pulls, stacks,
    worktrees = worktrees, branch = branch, offline = offline)

internal fun WorkspaceState.withRepositoryChanges(before: WorkspaceState, after: WorkspaceState) = copy(
    pulls = if (before.pulls != after.pulls) after.pulls else pulls,
    stacks = if (before.stacks != after.stacks) after.stacks else stacks,
    branch = if (before.branch != after.branch) after.branch else branch,
    worktrees = if (before.worktrees != after.worktrees) after.worktrees else worktrees,
    offline = if (before.offline != after.offline) after.offline else offline,
)

internal fun WorkspaceState.tabScope(): String? = repository?.let {
    ReviewSession(it.root.toString(), it.slug, account, 0).storageKey
}

internal data class WorkspaceTarget(val pr: Int? = null, val stack: Int? = null, val local: List<String>? = null,
                                    val creationHead: String? = null, val newStack: Boolean = false,
                                    val creationBase: String? = null) {
    companion object {
        fun of(stack: PrStack) = stack.number?.let { WorkspaceTarget(stack = it) }
            ?: WorkspaceTarget(local = listOf(stack.base) + stack.layers.map { it.branch })
    }
    fun resolve(stacks: List<PrStack>) = stacks.firstOrNull { of(it) == this }
    val restorable get() = creationHead == null && !newStack
    val title get() = when {
        newStack -> "New Stack"
        creationHead != null -> "New PR"
        pr != null -> "PR #$pr"
        stack != null -> "Stack #$stack"
        else -> "Stack · ${local?.lastOrNull().orEmpty()}"
    }
}

private data class SavedTab(val target: WorkspaceTarget, val pinned: Boolean)

internal class WorkspaceTabs(private val home: WorkspaceService, window: ToolWindow, panel: JComponent,
                             private val schedule: RefreshSchedule) :
    Disposable, ContentManagerListener {
    private val manager = window.contentManager
    private val factory = ContentFactory.getInstance()
    private val inbox = factory.createContent(panel, "ProStacked", true).apply {
        isCloseable = false
        isPinned = true
        isPinnable = false
    }
    private val preferences = PropertiesComponent.getInstance(home.project)
    private val entries = linkedMapOf<Content, Entry>()
    private var previous = home.state
    private var key: String? = null
    private var restoring = false
    private var disposed = false
    private val unsubscribe: () -> Unit

    init {
        home.tabs = this
        // JetBrains reads this header property as a string.
        window.component.putClientProperty("HideIdLabel", "true")
        manager.addContent(inbox, 0)
        manager.addContentManagerListener(this)
        unsubscribe = home.listen { state ->
            val before = previous
            previous = state
            val next = state.tabScope()?.let { "prostacked.tabs.${home.demo}.$it" }
            if (next != key) {
                restoring = true
                try {
                    entries.keys.toList().forEach { manager.removeContent(it, true) }
                    key = next
                    if (next != null) {
                        val saved = runCatching { json.fromJson(preferences.getValue(next), Array<SavedTab>::class.java) }.getOrNull()
                        saved?.distinctBy { it.target }?.forEach { add(it.target, it.pinned) }
                        manager.setSelectedContent(inbox)
                    }
                } finally { restoring = false }
            } else if (before != state) entries.values.toList().forEach { it.session?.updateRepository(before, state) }
        }
    }

    private fun save() {
        if (disposed || restoring || home.project.isDisposed) return
        val name = key ?: return
        val tabs = manager.contents.mapNotNull { content ->
            entries[content]?.target?.takeIf { it.restorable }?.let { SavedTab(it, content.isPinned) }
        }
        preferences.setValue(name, json.toJson(tabs))
    }

    fun watchReviewEditor(owner: WorkspaceService, editor: JComponent): (() -> Unit)? =
        entries.values.firstOrNull { it.session === owner }?.watchEditor(editor)

    fun refreshVisibleChecks() {
        entries.values.forEach { it.refreshChecks() }
    }

    fun active() = entries[manager.selectedContent]?.session ?: home

    // Browsing is independent, but every tab still uses the same working tree.
    fun checkoutInUseByOther(owner: WorkspaceService): Boolean =
        (listOf(home) + entries.values.mapNotNull { it.session }).any {
            it !== owner && it.checkoutInUse
        }

    fun select(session: WorkspaceService) {
        val content = if (session === home) inbox else entries.values.firstOrNull { it.session === session }?.content ?: return
        if (manager.selectedContent !== content) manager.setSelectedContent(content)
    }

    fun close(session: WorkspaceService) {
        val content = entries.values.firstOrNull { it.session === session }?.content ?: return
        manager.removeContent(content, true)
    }

    private fun find(target: WorkspaceTarget) = entries.values.firstOrNull { it.target == target }

    private fun add(target: WorkspaceTarget, pinned: Boolean = false): Entry {
        val entry = Entry(target)
        entries[entry.content] = entry
        manager.addContent(entry.content)
        entry.content.isPinned = pinned
        save()
        return entry
    }

    fun openCreation() = openForm(WorkspaceTarget(creationHead = home.state.branch))

    /** The stack stays as the origin, so the created PR opens with its stack context. */
    fun openLayerCreation(layer: LayerPullRequest) {
        val target = WorkspaceTarget(creationHead = layer.head, creationBase = layer.base)
        val entry = find(target) ?: add(target).apply { this.layer = layer; origin = layer.stack }
        entry.show()
    }

    fun openStackCreation() = openForm(WorkspaceTarget(newStack = true))

    private fun openForm(target: WorkspaceTarget) {
        val entry = find(target) ?: add(target)
        entry.show()
    }

    fun openReview(pr: PullRequest, origin: PrStack? = null) {
        val target = WorkspaceTarget(pr = pr.number)
        val entry = find(target) ?: add(target)
        entry.content.description = pr.title
        entry.pr = pr
        entry.origin = origin
        entry.show()
    }

    fun openStack(stack: PrStack, branch: String?, source: WorkspaceService, resolve: Boolean = false) {
        val target = WorkspaceTarget.of(stack)
        val entry = find(target)
            ?: entries.values.firstOrNull { it.session === source && source.state.stack == stack }
            ?: add(target)
        entry.stack = stack
        entry.branch = branch
        val loaded = entry.session
        entry.show()
        if (loaded != null && (resolve || source === loaded || loaded.state.stack != stack) && !loaded.state.busy)
            loaded.loadStack(stack, branch)
        if (resolve) entry.resolveStack()
    }

    override fun selectionChanged(event: ContentManagerEvent) {
        if (restoring || disposed || event.content !== manager.selectedContent) return
        val entry = entries[event.content] ?: return
        entry.activate()
    }

    override fun contentRemoveQuery(event: ContentManagerEvent) {
        if (disposed || restoring || home.project.isDisposed) return
        val entry = entries[event.content] ?: return
        val state = entry.session?.state ?: return
        if ((state.busy && state.openingPr == null) || state.activeFixThreads.isNotEmpty()) {
            event.consume()
            entry.session?.message("Wait for the operation to finish or cancel it before closing this tab.")
        } else if (entry.hasUnsavedForm() && !confirm(home.project, "Discard ${entry.target.title} changes?",
                "Closing this tab will discard your unsaved changes.", "Discard")) {
            event.consume()
        }
    }

    override fun contentRemoved(event: ContentManagerEvent) {
        val entry = entries.remove(event.content) ?: return
        entry.release()
        save()
    }

    private inner class Entry(var target: WorkspaceTarget) {
        val panel = JPanel(BorderLayout())
        val content = factory.createContent(panel, target.title, true).apply {
            isCloseable = true
            addPropertyChangeListener { if (it.propertyName == Content.PROP_PINNED) save() }
        }
        var pr: PullRequest? = null
        var origin: PrStack? = null
        var stack: PrStack? = null
        var branch: String? = null
        var layer: LayerPullRequest? = null
        var session: WorkspaceService? = null
        private var view: Disposable? = null
        private var refresh: VisibleWorkspaceRefresh? = null

        fun refreshChecks() {
            if (session?.state?.showChecks == true && !panel.isShowing) refresh?.refreshNow()
        }

        fun watchEditor(editor: JComponent) = refresh?.watchEditor(editor)

        fun hasUnsavedForm() = when (val form = view) {
            is PullRequestCreationPanel -> form.hasUnsavedChanges()
            is StackCreationPanel -> form.hasUnsavedChanges()
            else -> false
        }

        private fun selectHead(name: String): Boolean {
            val next = if (name == target.creationHead) target else WorkspaceTarget(creationHead = name)
            val existing = find(next)?.takeUnless { it === this }
            if (existing != null) {
                existing.show()
                return false
            }
            target = next
            content.description = "New pull request · $name"
            return true
        }

        private fun created(next: WorkspaceTarget, description: String) {
            val existing = find(next)
            view?.let { Disposer.dispose(it) }
            view = null
            if (existing != null) {
                existing.show()
                manager.removeContent(content, true)
            } else {
                target = next
                content.displayName = next.title
                content.description = description
                content.isPinnable = true
                save()
                panel.removeAll()
                showDetails(requireNotNull(session))
                show()
            }
        }

        fun resolveStack() {
            (view as? StackOverviewPanel)?.requestResolution()
        }

        fun show() {
            if (manager.selectedContent !== content) manager.setSelectedContent(content)
            else activate()
        }

        fun activate() {
            session?.let { service ->
                if (service.state.snapshot != null) SwingUtilities.invokeLater {
                    if (!disposed && active() === service) service.activateEditor()
                }
                return
            }
            panel.removeAll()
            val service = WorkspaceService(home.project, home)
            session = service
            service.listen { state ->
                content.icon = if (state.busy || state.activeFixThreads.isNotEmpty()) AnimatedIcon.Default.INSTANCE else null
                state.stack?.let {
                    val updated = WorkspaceTarget.of(it)
                    if (target != updated) {
                        target = updated
                        content.displayName = updated.title
                        save()
                    }
                    content.description = it.toString()
                }
            }
            if (!target.restorable) {
                content.isPinnable = false
                val form = if (target.newStack) {
                    StackCreationPanel(service) { result ->
                        stack = result
                        created(WorkspaceTarget.of(result), result.toString())
                    }
                } else {
                    val head = requireNotNull(target.creationHead)
                    content.description = "New pull request · $head"
                    PullRequestCreationPanel(service, head, ::selectHead, layer) { result ->
                        pr = result
                        created(WorkspaceTarget(pr = result.number), result.title)
                    }
                }
                view = form
                panel.add(form)
                panel.revalidate()
                panel.repaint()
                return
            }
            showDetails(service)
        }

        private fun showDetails(service: WorkspaceService) {
            val number = target.pr
            if (number != null) {
                val cards = JPanel(CardLayout())
                fun load() {
                    val pull = pr ?: home.state.pulls.firstOrNull { it.number == number }
                    if (pull != null) service.loadReview(pull, origin)
                    else service.task("Finding PR #$number", { token ->
                        token.check()
                        check(!service.state.offline && !service.demo) { "Reconnect to load PR #$number." }
                        service.github().pull(requireNotNull(service.state.repository), number)
                    }) {
                        pr = it
                        service.loadReview(it, origin)
                    }
                }
                val opening = PrOpeningPanel(null, service::cancel, ::load)
                val details = PrDetailsPanel(service)
                view = details
                cards.add(opening, "opening")
                cards.add(details, "details")
                content.setPreferredFocusedComponent {
                    if (details.isVisible) details.preferredFocus else null
                }
                panel.add(cards)
                service.listen { state ->
                    if (state.snapshot == null) {
                        val item = state.openingPr
                        if (item != null) opening.update(item, state.busy, state.message)
                        else opening.lookup(number, state.busy, state.message)
                    }
                    (cards.layout as CardLayout).show(cards, if (state.snapshot == null) "opening" else "details")
                    state.snapshot?.pr?.let { content.description = it.title }
                }
                load()
            } else {
                val current = stack ?: target.resolve(home.state.stacks)
                if (current == null) {
                    panel.add(JBLabel("Stack unavailable. Refresh ProStacked and reopen this stack."))
                    session = null
                    service.dispose()
                    return
                }
                val details = StackOverviewPanel(service)
                view = details
                panel.add(details)
                service.loadStack(current, branch)
            }
            refresh = VisibleWorkspaceRefresh(listOf(panel), schedule = schedule,
                eligible = { !service.demo && !service.state.busy && !service.state.offline &&
                    (number == null || service.state.snapshot != null) },
                refresh = {
                    service.refreshInBackground(home.state.pulls.any { it.state != "open" }, number != null, number == null,
                        checksOnly = number != null && !panel.isShowing && service.state.showChecks) {
                        session === service && (panel.isShowing || refresh?.isVisible() == true)
                    }
                }, cancel = service::cancelBackgroundRefresh)
            panel.revalidate()
            panel.repaint()
        }

        fun release() {
            refresh?.dispose()
            view?.let { Disposer.dispose(it) }
            if (!disposed && !home.project.isDisposed) session?.closeEditors()
            session?.dispose()
            session = null
        }
    }

    override fun dispose() {
        disposed = true
        manager.removeContentManagerListener(this)
        unsubscribe()
        entries.values.toList().forEach { it.release() }
        entries.clear()
        home.tabs = null
    }
}
