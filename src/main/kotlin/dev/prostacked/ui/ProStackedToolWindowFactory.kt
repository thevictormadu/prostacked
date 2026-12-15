package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.awt.RelativePoint
import java.awt.datatransfer.StringSelection
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.ListPopup
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowContentUiType
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.SearchTextField
import com.intellij.ui.popup.AbstractPopup
import com.intellij.ui.components.*
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.*
import javax.swing.event.DocumentEvent

class ProStackedToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val browser = BrowserPanel(WorkspaceService.get(project))
        Disposer.register(toolWindow.disposable, browser)
        val factory = ContentFactory.getInstance()
        toolWindow.contentManager.addContent(factory.createContent(browser.pullRequestsPanel, "Pull Requests", false))
        toolWindow.contentManager.addContent(factory.createContent(browser.stacksPanel, "Stacks", false))
        toolWindow.setContentUiType(ToolWindowContentUiType.TABBED, null)
        toolWindow.setTitleActions(listOf(
            browser.refreshAction(),
            object : DumbAwareAction("ProStacked Settings", "Configure CLI paths and project review preferences", AllIcons.General.Settings) {
                override fun actionPerformed(event: AnActionEvent) {
                    com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(project, dev.prostacked.settings.ProStackedConfigurable::class.java)
                }
            },
        ))
    }
}

internal class BrowserPanel(private val service: WorkspaceService) : Disposable {
    private val prs = DefaultListModel<PullRequest>()
    private val prList = SoftSelectionList(prs)
    private val stacks = DefaultListModel<PrStack>()
    private val stackList = SoftSelectionList(stacks)
    private val search = SearchTextField(false).apply {
        textEditor.emptyText.text = "Search pull requests"
        textEditor.accessibleContext.accessibleName = "Search pull requests"
        toolTipText = "Search by title, number, branch, or author"
    }
    private val preferences = com.intellij.ide.util.PropertiesComponent.getInstance(service.project)
    private var inboxKey: String? = null
    private var restoring = false
    private var groups = emptyMap<Int, InboxGroup>()
    private var groupByStack = false
    private val grouping = CompactFilterControl("Group by", { anchor ->
        val options = DefaultActionGroup()
        options.add(checkedOption("Stack", groupByStack) { setGrouping(it) })
        popup("Group by", options, anchor)
    }) { setGrouping(false) }

    private fun setGrouping(selected: Boolean) {
        groupByStack = selected
        persistInbox()
        renderLists(service.state)
    }
    private var filters = PullRequestFilter()
    private val filterControls = linkedMapOf<String, CompactFilterControl>()
    private val createPr = createIconButton("New pull request") { WorkspaceActions(service).createPr() }
    private val statusLabels = mutableListOf<JBLabel>()
    private val cancelButtons = mutableListOf<JButton>()
    val pullRequestsPanel = JPanel(CardLayout())
    private val prBrowserPanel = JPanel(BorderLayout())
    private val prDetailsPanel = PrDetailsPanel(service)
    private val prCreationPanel = PullRequestCreationPanel(service)
    private val openingPanel = PrOpeningPanel(service::backToPullRequests, service::cancel, service::retryOpenReview)
    val stacksPanel = JPanel(CardLayout())
    private val stackBrowserPanel = JPanel(BorderLayout())
    private val stackDetailsPanel = StackOverviewPanel(service)
    private val stackSearch = SearchTextField(false).apply {
        textEditor.emptyText.text = "Search stacks by branch, title, or number"
        textEditor.accessibleContext.accessibleName = "Search stacks"
    }
    private var stackStatus: String? = null
    private var currentStackOnly = false
    private val stackStatusFilter = CompactFilterControl("Status", { anchor ->
        val options = DefaultActionGroup()
        listOf("Checks failing", "Changes requested", "Needs sync").forEach { status ->
            options.add(checkedOption(status, stackStatus == status) { selected ->
                stackStatus = status.takeIf { selected }
                renderLists(service.state)
            })
        }
        popup("Status", options, anchor)
    }) { stackStatus = null; renderLists(service.state) }
    private val stackScopeFilter = CompactFilterControl("All stacks", { anchor ->
        val options = DefaultActionGroup()
        options.add(checkedOption("All stacks", !currentStackOnly) { currentStackOnly = false; renderLists(service.state) })
        options.add(checkedOption("Current stack", currentStackOnly) { selected ->
            currentStackOnly = selected
            renderLists(service.state)
        })
        popup("Scope", options, anchor)
    }) { currentStackOnly = false; renderLists(service.state) }
    private val createStack = createIconButton("New stack") { WorkspaceActions(service).createStack() }
    private val automaticRefresh = VisibleWorkspaceRefresh(
        listOf(pullRequestsPanel, stacksPanel),
        eligible = { !service.demo && !service.state.busy && !service.state.offline && service.state.repository != null },
        refresh = {
            val all = filters.needsClosedPullRequests
            service.refreshInBackground(all, prDetailsPanel.isShowing, stackDetailsPanel.isShowing) {
                (pullRequestsPanel.isShowing || stacksPanel.isShowing) && filters.needsClosedPullRequests == all
            }
        },
        cancel = service::cancelBackgroundRefresh,
        onShown = { if (service.state.repository == null && !service.state.busy) connectProject() },
    )
    private val unsubscribe: () -> Unit

    init {
        val filterRow = JPanel(FilterWrapLayout()).apply {
            isOpaque = false
            add(grouping)
            listOf("State", "Author", "Review", "Sort").forEach { name ->
                val control = CompactFilterControl(name, { anchor -> filterPopup(name, anchor) }) { clearFilter(name) }
                filterControls[name] = control
                add(control)
            }
        }

        val top = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(10, 12, 4, 12)
            add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(search, BorderLayout.CENTER)
                add(createPr, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(filterRow, BorderLayout.CENTER)
        }
        prList.apply {
            // Keep clipped rows inside the tool window; the renderer supplies the full-title tooltip.
            setExpandableItemsEnabled(false)
            cellRenderer = GroupedPullRequestRenderer(worktree = { pr -> service.state.repository?.let { repo ->
                dev.prostacked.core.worktreeLabel(service.state.worktrees, pr, repo.slug, repo.root) } }) { groups }
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            fixedCellHeight = JBUI.scale(52)
            // Let the viewport determine width, so titles ellipsize instead of pushing badges offscreen.
            fixedCellWidth = 0
            border = JBUI.Borders.empty(0, 8)
            emptyText.text = "Loading pull requests…"
            accessibleContext.accessibleName = "Pull requests"
        }
        Disposer.register(this, prDetailsPanel)
        prBrowserPanel.add(top, BorderLayout.NORTH)
        prBrowserPanel.add(listScrollPane(prList))
        prBrowserPanel.add(statusBar(), BorderLayout.SOUTH)
        pullRequestsPanel.add(prBrowserPanel, "list")
        pullRequestsPanel.add(prDetailsPanel, "details")
        pullRequestsPanel.add(openingPanel, "opening")
        pullRequestsPanel.add(prCreationPanel, "create")
        stackList.cellRenderer = StackListRenderer({ service.state.pulls }, { service.state.stackDetails }) { service.state.branch }
        stackList.fixedCellWidth = 0
        stackList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        stackBrowserPanel.add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            border = JBUI.Borders.empty(10, 12, 6, 12)
            add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                add(stackSearch, BorderLayout.CENTER)
                add(createStack, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                add(stackStatusFilter)
                add(stackScopeFilter)
            }, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        stackBrowserPanel.add(listScrollPane(stackList))
        stackBrowserPanel.add(statusBar(), BorderLayout.SOUTH)
        stacksPanel.add(stackBrowserPanel, "list"); stacksPanel.add(stackDetailsPanel, "details")
        Disposer.register(this, stackDetailsPanel)
        stackSearch.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) { renderLists(service.state) } })

        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) { if (!restoring) { filters = filters.copy(query = search.text); persistInbox(); renderLists(service.state) } }
        })
        // Returning from details or switching tabs starts with a neutral list.
        listOf(prList, stackList).forEach { list ->
            list.addHierarchyListener { event ->
                if (event.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && list.isShowing) {
                    list.clearSelection()
                }
            }
        }
        fun stackAt(point: Point): InboxGroup? {
            val index = prList.locationToIndex(point)
            if (index < 0) return null
            val pr = prs.getElementAt(index)
            val group = groups[pr.number]
            return group?.takeIf { stackHeaderLinkHit(it, pr, point, prList.getCellBounds(index, index), prList.font) }
        }
        fun openGroup(group: InboxGroup) {
            service.selectWorkspaceTab("Stacks")
            service.openStack(group.stack)
        }
        prList.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                prList.cursor = Cursor.getPredefinedCursor(if (stackAt(e.point) != null) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR)
            }
        })
        prList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) stackAt(e.point)?.let {
                    if (e.clickCount == 1) openGroup(it)
                    return
                }
                val index = prList.locationToIndex(e.point)
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && index >= 0 && prList.getCellBounds(index, index).contains(e.point)) {
                    prList.selectedValue?.let(service::openReview)
                }
            }
            override fun mousePressed(e: MouseEvent) { selectPopupRow(e) }
            override fun mouseReleased(e: MouseEvent) { selectPopupRow(e) }
            private fun selectPopupRow(e: MouseEvent) {
                if (!e.isPopupTrigger) return
                val index = prList.locationToIndex(e.point)
                if (index >= 0 && prList.getCellBounds(index, index).contains(e.point)) {
                    prList.selectedIndex = index
                    prList.selectedValue?.let { showPrMenu(it, e.point) }
                } else prList.clearSelection()
            }
        })
        prList.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "review")
        prList.actionMap.put("review", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { prList.selectedValue?.let(service::openReview) }
        })
        prList.inputMap.put(KeyStroke.getKeyStroke("alt ENTER"), "openStack")
        prList.actionMap.put("openStack", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { groups[prList.selectedValue?.number]?.let(::openGroup) }
        })
        prList.inputMap.put(KeyStroke.getKeyStroke("shift F10"), "prMenu")
        prList.inputMap.put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_CONTEXT_MENU, 0), "prMenu")
        prList.actionMap.put("prMenu", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) {
                val pr = prList.selectedValue ?: return
                val bounds = prList.getCellBounds(prList.selectedIndex, prList.selectedIndex)
                showPrMenu(pr, Point(bounds.x + JBUI.scale(8), bounds.y + bounds.height))
            }
        })
        stackList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = stackList.locationToIndex(e.point)
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && index >= 0 && stackList.getCellBounds(index, index).contains(e.point))
                    stackList.selectedValue?.let(service::openStack)
            }
        })
        stackList.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "overview")
        stackList.actionMap.put("overview", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { stackList.selectedValue?.let(service::openStack) }
        })
        unsubscribe = service.listen { state ->
            state.openingPr?.let { openingPanel.update(it, state.busy, state.message) }
            (pullRequestsPanel.layout as CardLayout).show(pullRequestsPanel, when {
                state.creatingPr -> "create"
                state.reviewDetails && state.openingPr != null -> "opening"
                state.reviewDetails && state.snapshot != null -> "details"
                else -> "list"
            })
            (stacksPanel.layout as CardLayout).show(stacksPanel, if (state.stack == null) "list" else "details")
            createStack.isEnabled = !state.busy && state.repository != null
            createPr.isEnabled = !state.busy && state.repository != null && !state.offline
            cancelButtons.forEach { it.isVisible = state.busy }
            statusLabels.forEach {
                it.icon = if (state.busy) com.intellij.ui.AnimatedIcon.Default.INSTANCE else null
                it.text = when {
                    state.busy -> state.message
                    state.offline -> "Offline · cached pull requests"
                    service.demo -> "Demo · ${state.branch.ifBlank { "sample data" }}"
                    state.message.contains("— complete") || state.message.startsWith("Double-click") -> state.branch
                    else -> state.message
                }
                it.toolTipText = "${state.repository?.slug.orEmpty()} · ${state.branch}\n${state.message}"
            }
            renderLists(state)
        }
    }

    private fun projectRoot(): Path? {
        val roots = service.roots()
        val projectPath = service.project.basePath?.let(Path::of)
        val candidates = roots.filter { service.demo || isGitWorkingDirectory(it) }
        return candidates.firstOrNull { it == projectPath } ?: candidates.firstOrNull()
    }

    private fun connectProject() {
        val root = projectRoot()
        if (root != null) service.connect(root)
        else service.message("No Git repository found. Open or initialize a Git repository, then refresh ProStacked.")
    }

    fun refreshAction() = object : DumbAwareAction("Refresh workspace", "Reload pull requests, stacks, and the active review", AllIcons.Actions.Refresh) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) { e.presentation.isEnabled = !service.state.busy }
        override fun actionPerformed(e: AnActionEvent) {
            service.clearPickerCaches()
            if (service.state.repository == null) connectProject()
            else service.refresh(filters.needsClosedPullRequests, includeStacks = true)
        }
    }

    private fun showPrMenu(pr: PullRequest, point: Point) {
        val group = DefaultActionGroup()
        fun item(title: String, icon: Icon, enabled: () -> Boolean = { true }, action: () -> Unit) {
            group.add(object : DumbAwareAction(title, null, icon) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled() }
                override fun actionPerformed(e: AnActionEvent) = action()
            })
        }
        item("Review PR", AllIcons.Actions.CheckOut, { !service.state.busy }) { service.openReview(pr) }
        item("View Pull Request in Browser", AllIcons.Vcs.Vendors.Github, { pr.url.isNotBlank() }) { BrowserUtil.browse(pr.url) }
        item("Copy Pull Request URL", AllIcons.Actions.Copy, { pr.url.isNotBlank() }) {
            CopyPasteManager.getInstance().setContents(StringSelection(pr.url))
        }
        JBPopupFactory.getInstance().createActionGroupPopup(null, group,
            DataManager.getInstance().getDataContext(prList), JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true)
            .show(RelativePoint(prList, point))
    }

    private fun statusBar() = JPanel(BorderLayout()).apply {
        border = JBUI.Borders.empty(5, 12)
        val label = JBLabel().apply {
            foreground = muted()
            font = font.deriveFont(font.size2D - 1)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) { showText(service.project, "Workspace status", service.state.message) }
            })
        }
        statusLabels.add(label)
        add(label)
        add(flatButton("", "Cancel current operation") { service.cancel() }.apply {
            icon = AllIcons.Actions.Cancel
            accessibleContext.accessibleName = "Cancel current operation"
            isVisible = false
            cancelButtons.add(this)
        }, BorderLayout.EAST)
    }

    private fun applyFilters(next: PullRequestFilter) {
        val loadClosed = next.needsClosedPullRequests && !filters.needsClosedPullRequests
        filters = next
        persistInbox()
        renderLists(service.state)
        if (loadClosed && !service.demo && !service.state.offline) service.refresh(true, includeStacks = false)
    }

    private fun clearFilter(name: String) = applyFilters(when (name) {
        "State" -> filters.copy(state = PullRequestState.ALL)
        "Author" -> filters.copy(author = null)
        "Review" -> filters.copy(review = PullRequestReview.ALL)
        else -> filters.copy(sort = PullRequestSort.UPDATED)
    })

    private fun popup(title: String, group: DefaultActionGroup, anchor: JComponent, searchable: Boolean = false): ListPopup =
        JBPopupFactory.getInstance().createActionGroupPopup(title, group,
            DataManager.getInstance().getDataContext(anchor),
            if (searchable) JBPopupFactory.ActionSelectionAid.SPEEDSEARCH else JBPopupFactory.ActionSelectionAid.MNEMONICS,
            true).apply {
            if (searchable) (this as AbstractPopup).apply {
                setSpeedSearchAlwaysShown()
                setSpeedSearchEmptyText("Search ${title.lowercase()}…")
            }
            setRequestFocus(true)
            setMinimumSize(JBUI.size(240, 0))
        }

    private fun checkedOption(text: String, selected: Boolean, enabled: Boolean = true, apply: (Boolean) -> Unit) =
        object : DumbAwareAction(text, null, if (selected) AllIcons.Actions.Checked else null) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) = apply(!selected)
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled }
        }

    private fun filterPopup(name: String, anchor: JComponent): ListPopup {
        val group = DefaultActionGroup()
        fun option(text: String, selected: Boolean, apply: () -> PullRequestFilter) {
            group.add(checkedOption(text, selected) { applyFilters(apply()) })
        }
        when (name) {
            "State" -> PullRequestState.entries.forEach { value -> option(value.label, filters.state == value) { filters.copy(state = value) } }
            "Review" -> PullRequestReview.entries.forEach { value -> option(value.label, filters.review == value) { filters.copy(review = value) } }
            "Sort" -> PullRequestSort.entries.forEach { value -> option(value.label, filters.sort == value) { filters.copy(sort = value) } }
            "Author" -> {
                option("Any author", filters.author == null) { filters.copy(author = null) }
                if (service.state.account.isNotBlank()) {
                    option("Me (${service.state.account})", filters.author == service.state.account) { filters.copy(author = service.state.account) }
                }
                group.addSeparator()
                val values = service.state.pulls.map { it.author }
                    .filter(String::isNotBlank).distinct().sortedBy(String::lowercase)
                values.filter { it != service.state.account }.forEach { value ->
                    option(value, filters.author == value) { filters.copy(author = value) }
                }
                if (values.isEmpty()) group.add(object : DumbAwareAction("No ${name.lowercase()}s in loaded PRs") {
                    override fun getActionUpdateThread() = ActionUpdateThread.EDT
                    override fun update(e: AnActionEvent) { e.presentation.isEnabled = false }
                    override fun actionPerformed(e: AnActionEvent) {}
                })
            }
        }
        return popup(if (name == "Sort") "Sort by" else name, group, anchor, searchable = name == "Author")
    }

    private fun persistInbox() {
        val key = inboxKey ?: return
        preferences.setValue("$key.filters", json.toJson(filters))
        preferences.setValue("$key.group", groupByStack)
    }

    private fun restoreInbox(state: WorkspaceState) {
        val repo = state.repository ?: return
        val key = "prostacked.inbox.${service.demo}.${repo.root}.${repo.slug}.${state.account}"
        if (key == inboxKey) return
        inboxKey = key
        restoring = true
        try {
            prList.clearSelection()
            stackList.clearSelection()
            filters = runCatching { json.fromJson(preferences.getValue("$key.filters"), PullRequestFilter::class.java) }.getOrNull()?.copy(label = null, assignee = null) ?: PullRequestFilter()
            groupByStack = preferences.getBoolean("$key.group", false)
            preferences.unsetValue("$key.selection")
            search.text = filters.query
        } finally { restoring = false }
        if (filters.needsClosedPullRequests && !service.demo && !state.offline) SwingUtilities.invokeLater {
            if (inboxKey == key && filters.needsClosedPullRequests && !service.state.busy) service.refresh(true, includeStacks = false)
        }
    }

    private fun renderLists(state: WorkspaceState) {
        restoreInbox(state)
        val descriptions = mapOf(
            "State" to filters.state.label.takeUnless { filters.state == PullRequestState.ALL },
            "Author" to filters.author,
            "Review" to filters.review.label.takeUnless { filters.review == PullRequestReview.ALL },
            "Sort" to filters.sort.label.takeUnless { filters.sort == PullRequestSort.UPDATED },
        )
        filterControls.forEach { (name, control) -> control.showValue(descriptions[name]) }
        grouping.showValue(if (groupByStack) "Stack" else null)
        val selected = prList.selectedValue?.number
        val filtered = filters.apply(state.pulls, state.account)
        val nextGroups = if (groupByStack) groupInbox(filtered, state.stacks)
            .flatMap { group -> group.visible.map { it.number to group } }.toMap() else emptyMap()
        val layoutChanged = nextGroups != groups
        groups = nextGroups
        val values = orderInbox(filtered, groups)
        prList.fixedCellHeight = if (groupByStack) -1 else JBUI.scale(52)
        if (layoutChanged || prs.elements().toList() != values) {
            prs.clear(); values.forEach(prs::addElement)
            values.firstOrNull { it.number == selected }?.let { prList.setSelectedValue(it, false) }
        }
        prList.emptyText.text = when {
            state.busy -> "Loading pull requests…"
            state.repository == null -> if (state.message.startsWith("No Git repository")) "No Git repository found" else "Refresh to load this project's pull requests"
            state.pulls.isEmpty() -> "No pull requests in this repository"
            else -> "No pull requests match these filters"
        }
        stackStatusFilter.showValue(stackStatus)
        stackScopeFilter.showValue(if (currentStackOnly) "Current stack" else null)
        val visibleStacks = filterStacks(state.stacks, stackSearch.text).filter { stack ->
            (!currentStackOnly || stack.layers.any { it.branch == state.branch }) &&
                (stackStatus == null || stackStatusBadges(stack, state.pulls, state.stackDetails).any { it.label == stackStatus })
        }
        stackList.emptyText.text = if (state.stacks.isEmpty()) "No stacks yet. Create a stack from your branches." else "No stacks match your search or filters"
        if (stacks.elements().toList() != visibleStacks) {
            val selectedStack = stackList.selectedValue
            stacks.clear(); visibleStacks.forEach(stacks::addElement)
            visibleStacks.firstOrNull { candidate -> selectedStack != null &&
                if (selectedStack.number != null) candidate.number == selectedStack.number
                else candidate.number == null && candidate.base == selectedStack.base &&
                    candidate.layers.map { it.branch } == selectedStack.layers.map { it.branch }
            }?.let { stackList.setSelectedValue(it, false) }
        }
        stackList.repaint()
        pullRequestsPanel.revalidate()
    }
    override fun dispose() { automaticRefresh.dispose(); prCreationPanel.dispose(); unsubscribe() }
}

/** Blend with the current theme instead of painting translucent renderer backgrounds. */
private class SoftSelectionList<T>(model: ListModel<T>) : JBList<T>(model) {
    override fun getSelectionBackground(): Color {
        val selection = super.getSelectionBackground() ?: return background
        val base = background ?: return selection
        fun blend(base: Int, selected: Int) = (base * 0.6 + selected * 0.4).toInt()
        return Color(blend(base.red, selection.red), blend(base.green, selection.green), blend(base.blue, selection.blue))
    }
    override fun getSelectionForeground(): Color = foreground
}

private fun listScrollPane(list: JList<*>) = JBScrollPane(list).apply {
    border = JBUI.Borders.empty()
    horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
}
private fun muted(): Color = JBColor.namedColor("Label.infoForeground", JBColor(0x73767C, 0x8B8D98))
private fun flatButton(text: String, tooltip: String, action: () -> Unit) = button(text, action).apply {
    isContentAreaFilled = false
    isBorderPainted = false
    border = JBUI.Borders.empty(4, 3)
    margin = JBUI.emptyInsets()
    toolTipText = tooltip
    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
}

private fun createIconButton(tooltip: String, action: () -> Unit) = flatButton("", tooltip, action).apply {
    icon = AllIcons.General.Add
    border = JBUI.Borders.empty()
    iconTextGap = 0
    // Bypass the IDE's minimum text-button width for this icon-only action.
    preferredSize = Dimension(icon.iconWidth, icon.iconHeight)
    minimumSize = preferredSize
    accessibleContext.accessibleName = tooltip
}

/** Keep all filters accessible when the user narrows the tool window. */
internal class FilterWrapLayout(private val initialWidth: Int = Int.MAX_VALUE) : FlowLayout(LEFT, JBUI.scale(6), JBUI.scale(2)) {
    override fun preferredLayoutSize(target: Container): Dimension {
        val available = (target.width - target.insets.left - target.insets.right - hgap * 2).takeIf { it > 0 } ?: initialWidth - hgap * 2
        var rowWidth = 0; var rowHeight = 0; var height = vgap; var width = 0
        target.components.filter { it.isVisible }.forEach { component ->
            val size = component.preferredSize
            if (rowWidth > 0 && rowWidth + hgap + size.width > available) {
                width = maxOf(width, rowWidth); height += rowHeight + vgap; rowWidth = 0; rowHeight = 0
            }
            if (rowWidth > 0) rowWidth += hgap
            rowWidth += size.width; rowHeight = maxOf(rowHeight, size.height)
        }
        return Dimension(maxOf(width, rowWidth) + hgap * 2 + target.insets.left + target.insets.right,
            height + rowHeight + vgap + target.insets.top + target.insets.bottom)
    }
    override fun minimumLayoutSize(target: Container) = Dimension(0, preferredLayoutSize(target).height)
}
