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
    private val prList = JBList(prs)
    private val stacks = DefaultListModel<PrStack>()
    private val stackList = JBList(stacks)
    private val search = SearchTextField(false).apply {
        textEditor.emptyText.text = "Search pull requests"
        textEditor.accessibleContext.accessibleName = "Search pull requests"
        toolTipText = "Search by title, number, branch, or author"
    }
    private val preferences = com.intellij.ide.util.PropertiesComponent.getInstance(service.project)
    private var inboxKey: String? = null
    private var restoring = false
    private var selectedNumber = -1
    private var groups = emptyMap<Int, InboxGroup>()
    private val grouping = JBCheckBox("Group by stack").apply {
        addActionListener { persistInbox(); renderLists(service.state) }
    }
    private val viewStack = ActionLink("Open stack") {
        groups[prList.selectedValue?.number]?.let { service.selectWorkspaceTab("Stacks"); service.openStack(it.stack, prList.selectedValue?.head) }
    }
    private var filters = PullRequestFilter()
    private val filterControls = linkedMapOf<String, CompactFilterControl>()
    private val quickFilters = ActionLink("").apply {
        icon = AllIcons.General.Filter
        toolTipText = "Quick filters"
        accessibleContext.accessibleName = "Quick filters"
        addActionListener { showQuickFilters() }
    }
    private val createPr = button("New Pull Request…") { WorkspaceActions(service).createPr() }.apply { icon = AllIcons.General.Add }
    private val counts = JBLabel().apply { foreground = muted() }
    private val statusLabels = mutableListOf<JBLabel>()
    private val cancelButtons = mutableListOf<JButton>()
    val pullRequestsPanel = JPanel(CardLayout())
    private val prBrowserPanel = JPanel(BorderLayout())
    private val prDetailsPanel = PrDetailsPanel(service)
    private val prCreationPanel = PullRequestCreationPanel(service)
    private val openingPanel = PrOpeningPanel(service::backFromReview, service::cancel, service::retryOpenReview)
    val stacksPanel = JPanel(CardLayout())
    private val stackBrowserPanel = JPanel(BorderLayout())
    private val stackDetailsPanel = StackOverviewPanel(service)
    private val stackSearch = SearchTextField(false).apply {
        textEditor.emptyText.text = "Search stacks by branch, title, or number"
        textEditor.accessibleContext.accessibleName = "Search stacks"
    }
    private val stackCounts = JBLabel().apply { foreground = muted() }
    private val createStack = button("New Stack…") { WorkspaceActions(service).createStack() }.apply { icon = AllIcons.General.Add }
    private val automaticRefresh = VisibleWorkspaceRefresh(
        listOf(pullRequestsPanel, stacksPanel),
        eligible = { !service.demo && !service.state.busy && !service.state.offline && service.state.repository != null },
        refresh = {
            val all = filters.needsClosedPullRequests
            service.refreshInBackground(all) {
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
            add(quickFilters)
            add(grouping)
            add(viewStack)
            listOf("State", "Author", "Label", "Assignee", "Review", "Sort").forEach { name ->
                val control = CompactFilterControl(name, { anchor -> filterPopup(name, anchor) }) { clearFilter(name) }
                filterControls[name] = control
                add(control)
            }
        }

        val top = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(10, 12, 4, 12)
            add(search, BorderLayout.NORTH)
            add(filterRow, BorderLayout.CENTER)
            add(JPanel(BorderLayout()).apply {
                isOpaque = false
                border = JBUI.Borders.empty(3, 0, 6, 0)
                add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { isOpaque = false; add(createPr) }, BorderLayout.WEST)
                add(counts, BorderLayout.EAST)
            }, BorderLayout.SOUTH)
        }
        prList.apply {
            // Keep clipped rows inside the tool window; the renderer supplies the full-title tooltip.
            setExpandableItemsEnabled(false)
            val prRenderer = PullRequestCellRenderer()
            cellRenderer = ListCellRenderer { list, pr, index, selected, focus ->
                val cell = prRenderer.getListCellRendererComponent(list, pr, index, selected, focus)
                val group = groups[pr.number]
                if (group?.visible?.firstOrNull()?.number == pr.number) JPanel(BorderLayout()).apply {
                    add(JBLabel(group.label).apply { border = JBUI.Borders.empty(6, 8, 2, 0) }, BorderLayout.NORTH)
                    add(cell, BorderLayout.CENTER)
                } else cell
            }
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
        stackList.cellRenderer = StackListRenderer { service.state.branch }
        stackList.fixedCellWidth = 0
        stackList.selectionMode = ListSelectionModel.SINGLE_SELECTION
        stackBrowserPanel.add(JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            border = JBUI.Borders.empty(10, 12, 6, 12)
            add(stackSearch, BorderLayout.NORTH)
            add(JPanel(BorderLayout()).apply { add(createStack, BorderLayout.WEST); add(stackCounts, BorderLayout.EAST) })
        }, BorderLayout.NORTH)
        stackBrowserPanel.add(listScrollPane(stackList))
        stackBrowserPanel.add(statusBar(), BorderLayout.SOUTH)
        stacksPanel.add(stackBrowserPanel, "list"); stacksPanel.add(stackDetailsPanel, "details")
        Disposer.register(this, stackDetailsPanel)
        stackSearch.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) { renderLists(service.state) } })

        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) { if (!restoring) { filters = filters.copy(query = search.text); persistInbox(); renderLists(service.state) } }
        })
        prList.addListSelectionListener {
            if (!it.valueIsAdjusting) {
                if (!restoring && prList.selectedValue != null) {
                    selectedNumber = prList.selectedValue.number
                    inboxKey?.let { key -> preferences.setValue("$key.selection", selectedNumber, -1) }
                }
                updateStackLink()
            }
        }
        prList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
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
        "Label" -> filters.copy(label = null)
        "Assignee" -> filters.copy(assignee = null)
        "Review" -> filters.copy(review = PullRequestReview.ALL)
        else -> filters.copy(sort = PullRequestSort.UPDATED)
    })

    private fun popup(title: String, group: DefaultActionGroup, anchor: JComponent): ListPopup =
        JBPopupFactory.getInstance().createActionGroupPopup(title, group,
            DataManager.getInstance().getDataContext(anchor), JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true).apply {
            // Native speed search normally stays hidden until typing starts. Keep its field
            // visible from the moment any filter picker opens, including Quick Filters.
            (this as AbstractPopup).apply {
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

    private fun showQuickFilters() {
        val account = service.state.account
        val group = DefaultActionGroup()
        group.add(checkedOption("Open", filters.state == PullRequestState.OPEN) { on ->
            applyFilters(filters.copy(state = if (on) PullRequestState.OPEN else PullRequestState.ALL))
        })
        group.add(checkedOption("Your pull requests", filters.author == account, account.isNotBlank()) { on ->
            applyFilters(filters.copy(author = account.takeIf { on }))
        })
        group.add(checkedOption("Assigned to you", filters.assignee == account, account.isNotBlank()) { on ->
            applyFilters(filters.copy(assignee = account.takeIf { on }))
        })
        group.add(checkedOption("Review requests", filters.review == PullRequestReview.REQUESTED, account.isNotBlank()) { on ->
            applyFilters(filters.copy(review = if (on) PullRequestReview.REQUESTED else PullRequestReview.ALL))
        })
        group.addSeparator()
        val count = activeFilterCount()
        group.add(object : DumbAwareAction("Clear $count ${if (count == 1) "Filter" else "Filters"}") {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = count > 0 }
            override fun actionPerformed(e: AnActionEvent) {
                applyFilters(PullRequestFilter(query = filters.query, state = PullRequestState.ALL, sort = filters.sort))
            }
        })
        popup("Quick Filters", group, quickFilters).showUnderneathOf(quickFilters)
    }

    private fun activeFilterCount() = listOf(filters.state != PullRequestState.ALL, filters.author != null,
        filters.label != null, filters.assignee != null, filters.review != PullRequestReview.ALL).count { it }

    private fun filterPopup(name: String, anchor: JComponent): ListPopup {
        val group = DefaultActionGroup()
        fun option(text: String, selected: Boolean, apply: () -> PullRequestFilter) {
            group.add(checkedOption(text, selected) { applyFilters(apply()) })
        }
        when (name) {
            "State" -> PullRequestState.entries.forEach { value -> option(value.label, filters.state == value) { filters.copy(state = value) } }
            "Review" -> PullRequestReview.entries.forEach { value -> option(value.label, filters.review == value) { filters.copy(review = value) } }
            "Sort" -> PullRequestSort.entries.forEach { value -> option(value.label, filters.sort == value) { filters.copy(sort = value) } }
            else -> {
                val selected = when (name) { "Author" -> filters.author; "Label" -> filters.label; else -> filters.assignee }
                fun withValue(value: String?) = when (name) {
                    "Author" -> filters.copy(author = value)
                    "Label" -> filters.copy(label = value)
                    else -> filters.copy(assignee = value)
                }
                option("Any ${name.lowercase()}", selected == null) { withValue(null) }
                if (name != "Label" && service.state.account.isNotBlank()) {
                    option("Me (${service.state.account})", selected == service.state.account) { withValue(service.state.account) }
                }
                group.addSeparator()
                val values = service.state.pulls.flatMap { pr -> when (name) {
                    "Author" -> listOf(pr.author)
                    "Label" -> pr.labels.orEmpty()
                    else -> pr.assignees.orEmpty()
                } }.filter(String::isNotBlank).distinct().sortedBy(String::lowercase)
                values.filter { name == "Label" || it != service.state.account }.forEach { value ->
                    option(value, selected == value) { withValue(value) }
                }
                if (values.isEmpty()) group.add(object : DumbAwareAction("No ${name.lowercase()}s in loaded PRs") {
                    override fun getActionUpdateThread() = ActionUpdateThread.EDT
                    override fun update(e: AnActionEvent) { e.presentation.isEnabled = false }
                    override fun actionPerformed(e: AnActionEvent) {}
                })
            }
        }
        return popup(if (name == "Sort") "Sort by" else name, group, anchor)
    }

    private fun updateStackLink() {
        val group = groups[prList.selectedValue?.number]
        viewStack.isVisible = group != null
        viewStack.isEnabled = !service.state.busy
        viewStack.text = group?.stack?.number?.let { "Open stack #$it" } ?: "Open stack"
    }

    private fun persistInbox() {
        val key = inboxKey ?: return
        preferences.setValue("$key.filters", json.toJson(filters))
        preferences.setValue("$key.group", grouping.isSelected)
    }

    private fun restoreInbox(state: WorkspaceState) {
        val repo = state.repository ?: return
        val key = "prostacked.inbox.${service.demo}.${repo.root}.${repo.slug}.${state.account}"
        if (key == inboxKey) return
        inboxKey = key
        restoring = true
        try {
            prList.clearSelection()
            filters = runCatching { json.fromJson(preferences.getValue("$key.filters"), PullRequestFilter::class.java) }.getOrNull() ?: PullRequestFilter()
            grouping.isSelected = preferences.getBoolean("$key.group", false)
            selectedNumber = preferences.getInt("$key.selection", -1)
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
            "Author" to filters.author, "Label" to filters.label, "Assignee" to filters.assignee,
            "Review" to filters.review.label.takeUnless { filters.review == PullRequestReview.ALL },
            "Sort" to filters.sort.label.takeUnless { filters.sort == PullRequestSort.UPDATED },
        )
        filterControls.forEach { (name, control) -> control.showValue(descriptions[name]) }
        quickFilters.toolTipText = "Quick filters · ${activeFilterCount()} active"
        val selected = prList.selectedValue?.number ?: selectedNumber
        val filtered = filters.apply(state.pulls, state.account)
        val nextGroups = if (grouping.isSelected) groupInbox(filtered, state.stacks)
            .flatMap { group -> group.visible.map { it.number to group } }.toMap() else emptyMap()
        val layoutChanged = nextGroups != groups
        groups = nextGroups
        val values = orderInbox(filtered, groups)
        prList.fixedCellHeight = if (grouping.isSelected) -1 else JBUI.scale(52)
        if (layoutChanged || prs.elements().toList() != values) {
            prs.clear(); values.forEach(prs::addElement)
            values.firstOrNull { it.number == selected }?.let { prList.setSelectedValue(it, false) }
        }
        updateStackLink()
        counts.text = "${values.size} ${if (values.size == 1) "pull request" else "pull requests"}"
        prList.emptyText.text = when {
            state.busy -> "Loading pull requests…"
            state.repository == null -> if (state.message.startsWith("No Git repository")) "No Git repository found" else "Refresh to load this project's pull requests"
            state.pulls.isEmpty() -> "No pull requests in this repository"
            else -> "No pull requests match these filters"
        }
        val visibleStacks = filterStacks(state.stacks, stackSearch.text)
        stackCounts.text = "${visibleStacks.size} ${if (visibleStacks.size == 1) "stack" else "stacks"}"
        stackList.emptyText.text = if (state.stacks.isEmpty()) "No stacks yet. Create a stack from your branches." else "No stacks match your search"
        if (stacks.elements().toList() != visibleStacks) {
            val selectedStack = stackList.selectedValue
            stacks.clear(); visibleStacks.forEach(stacks::addElement)
            visibleStacks.firstOrNull { candidate -> selectedStack != null &&
                if (selectedStack.number != null) candidate.number == selectedStack.number
                else candidate.number == null && candidate.base == selectedStack.base &&
                    candidate.layers.map { it.branch } == selectedStack.layers.map { it.branch }
            }?.let { stackList.setSelectedValue(it, false) }
        }
        pullRequestsPanel.revalidate()
    }
    override fun dispose() { automaticRefresh.dispose(); prCreationPanel.dispose(); unsubscribe() }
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

/** Keep all filters accessible when the user narrows the tool window. */
internal class FilterWrapLayout : FlowLayout(LEFT, JBUI.scale(6), JBUI.scale(2)) {
    override fun preferredLayoutSize(target: Container): Dimension {
        val available = (target.width - target.insets.left - target.insets.right - hgap * 2).takeIf { it > 0 } ?: Int.MAX_VALUE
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
