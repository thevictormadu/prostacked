package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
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
import com.intellij.ui.SearchTextField
import com.intellij.ui.popup.AbstractPopup
import com.intellij.ui.components.*
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.*
import javax.swing.event.DocumentEvent

class ProStackedToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val service = WorkspaceService.get(project)
        val preferences = com.intellij.ide.util.PropertiesComponent.getInstance(project)
        val key = "prostacked.refreshIntervalSeconds"
        val schedule = RefreshSchedule(preferences.getInt(key, RefreshInterval.MINUTE.seconds)) {
            preferences.setValue(key, it, RefreshInterval.MINUTE.seconds)
        }
        val browser = BrowserPanel(service, schedule)
        Disposer.register(toolWindow.disposable, browser)
        val tabs = WorkspaceTabs(service, toolWindow, browser.pullRequestsPanel, schedule)
        Disposer.register(toolWindow.disposable, tabs)
        toolWindow.setContentUiType(ToolWindowContentUiType.TABBED, null)
        val host = project.getService(WorkspaceHost::class.java)
        host.browser = browser
        host.schedule = schedule
        Disposer.register(toolWindow.disposable) { host.browser = null; host.schedule = null }
        val actions = ActionManager.getInstance()
        toolWindow.setTitleActions(listOf(
            actions.getAction("ProStacked.New"),
            workspaceRefreshAction(actions.getAction("ProStacked.Refresh"), schedule),
        ))
        toolWindow.setAdditionalGearActions(DefaultActionGroup(actions.getAction("ProStacked.Settings")))
    }
}

internal class BrowserPanel(private val service: WorkspaceService, private val schedule: RefreshSchedule) : Disposable {
    private val prs = DefaultListModel<PullRequest>()
    private val prList = object : SoftSelectionList<PullRequest>(prs) {
        override fun getToolTipText(event: MouseEvent): String? = pullRequestToolTip(event.point)
    }
    private val stacks = DefaultListModel<PrStack>()
    private val stackList = SoftSelectionList(stacks)
    private val search = SearchTextField(false).apply {
        textEditor.emptyText.text = "Search pull requests and stacks"
        com.intellij.ui.components.TextComponentEmptyText.setupPlaceholderVisibility(textEditor)
        textEditor.accessibleContext.accessibleName = "Search pull requests and stacks"
        toolTipText = "Search by title, number, branch, author, or GitHub PR URL"
    }
    private val openUrl = com.intellij.ui.components.ActionLink("Open PR from URL").apply {
        isVisible = false
        addActionListener {
            PullRequestLink.parse(search.text)?.let { PullRequestNavigation.open(service.project, it) }
        }
    }
    private val preferences = com.intellij.ide.util.PropertiesComponent.getInstance(service.project)
    private var inboxKey: String? = null
    private var restoring = false
    private var groups = emptyMap<Int, InboxGroup>()
    private var groupByStack = true
    private var type = InboxType.ALL
    private val collapsed = mutableSetOf<String>()
    private val typeFilter = CompactFilterControl("Show", { anchor ->
        val menu = DefaultActionGroup()
        InboxType.entries.forEach { item ->
            menu.add(checkedOption(item.label, type == item) { selectType(item) })
        }
        popup("Show", menu, anchor)
    }, InboxType.ALL.label) { selectType(InboxType.ALL) }

    private fun selectType(value: InboxType) {
        type = value
        persistInbox()
        renderLists(service.state)
    }
    private val grouping = CompactFilterControl("Group", { anchor ->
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
    private val statusLabels = mutableListOf<JBLabel>()
    private val cancelToolbars = mutableListOf<ActionToolbar>()
    val pullRequestsPanel = JPanel(BorderLayout())
    private val lists = JPanel(CardLayout())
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
    private val stackScopeFilter = CompactFilterControl("Scope", { anchor ->
        val options = DefaultActionGroup()
        options.add(checkedOption("All stacks", !currentStackOnly) { currentStackOnly = false; renderLists(service.state) })
        options.add(checkedOption("Current stack", currentStackOnly) { selected ->
            currentStackOnly = selected
            renderLists(service.state)
        })
        popup("Scope", options, anchor)
    }, "All stacks") { currentStackOnly = false; renderLists(service.state) }
    private val automaticRefresh = VisibleWorkspaceRefresh(
        listOf(pullRequestsPanel), schedule = schedule,
        eligible = { !service.demo && !service.state.busy && !service.state.offline && service.state.repository != null },
        refresh = {
            val all = filters.needsClosedPullRequests
            service.refreshInBackground(all, false, false) {
                pullRequestsPanel.isShowing && filters.needsClosedPullRequests == all
            }
        },
        cancel = service::cancelBackgroundRefresh,
        onShown = { if (service.state.repository == null && !service.state.busy) connectProject() },
    )
    private val unsubscribe: () -> Unit

    init {
        val filterRow = JPanel(FilterWrapLayout()).apply {
            isOpaque = false
            add(typeFilter)
            add(grouping)
            add(stackStatusFilter)
            add(stackScopeFilter)
            listOf("State", "Author", "Review", "Sort").forEach { name ->
                val control = CompactFilterControl(name, { anchor -> filterPopup(name, anchor) }) { clearFilter(name) }
                filterControls[name] = control
                add(control)
            }
        }

        val top = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(10, 12, 4, 12)
            add(JPanel(BorderLayout()).apply {
                isOpaque = false
                add(search, BorderLayout.NORTH)
                add(openUrl, BorderLayout.SOUTH)
            }, BorderLayout.NORTH)
            add(filterRow, BorderLayout.CENTER)
        }
        prList.apply {
            // Keep clipped rows inside the tool window; the renderer supplies the full-title tooltip.
            setExpandableItemsEnabled(false)
            cellRenderer = GroupedPullRequestRenderer(collapsed = { it.key in collapsed }, worktree = { pr -> service.state.repository?.let { repo ->
                dev.prostacked.core.worktreeLabel(service.state.worktrees, pr, repo.slug, repo.root) } },
                current = { it.isCheckedOut(service.state) }) { groups }
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            fixedCellHeight = JBUI.scale(52)
            // Let the viewport determine width, so titles ellipsize instead of pushing badges offscreen.
            fixedCellWidth = 0
            border = JBUI.Borders.empty(0, 8)
            emptyText.text = dev.prostacked.ProStackedBundle.message("empty.prs.loading")
            accessibleContext.accessibleName = "Pull requests"
        }
        pullRequestsPanel.add(top, BorderLayout.NORTH)
        lists.add(listScrollPane(prList), "prs")
        lists.add(listScrollPane(stackList), "stacks")
        pullRequestsPanel.add(lists)
        pullRequestsPanel.add(statusBar(), BorderLayout.SOUTH)
        stackList.cellRenderer = StackListRenderer({ service.state.pulls }, { service.state.stackDetails }) { service.state.branch }
        stackList.fixedCellWidth = 0
        stackList.selectionMode = ListSelectionModel.SINGLE_SELECTION

        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                openUrl.isVisible = PullRequestLink.parse(search.text) != null
                if (!restoring) { filters = filters.copy(query = search.text); persistInbox(); renderLists(service.state) }
            }
        })
        search.textEditor.addActionListener {
            PullRequestLink.parse(search.text)?.let { PullRequestNavigation.open(service.project, it) }
        }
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
        fun headerAt(index: Int, point: Point): InboxGroup? {
            val pr = prs.getElementAt(index)
            val group = groups[pr.number] ?: return null
            return group.takeIf { stackHeaderHit(it, pr, point, prList.getCellBounds(index, index), prList.font, it.key in collapsed) }
        }
        fun openGroup(group: InboxGroup) {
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
                if (e.clickCount == 1 && SwingUtilities.isLeftMouseButton(e) && index >= 0 && prList.getCellBounds(index, index).contains(e.point)) {
                    val pr = prs.getElementAt(index)
                    val group = groups[pr.number]
                    if (group != null && group.visible.firstOrNull() == pr && e.y - prList.getCellBounds(index,index).y < stackHeaderHeight(prList.font)) {
                        if (!collapsed.add(group.key)) collapsed.remove(group.key)
                        prs.clear()
                        renderLists(service.state)
                    } else service.openReview(pr)
                }
            }
            override fun mousePressed(e: MouseEvent) { selectPopupRow(e) }
            override fun mouseReleased(e: MouseEvent) { selectPopupRow(e) }
            private fun selectPopupRow(e: MouseEvent) {
                if (!e.isPopupTrigger) return
                val index = prList.locationToIndex(e.point)
                if (index >= 0 && prList.getCellBounds(index, index).contains(e.point)) {
                    headerAt(index, e.point)?.let { return showStackMenu(it.stack, prList, e.point) }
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
                val point = Point(bounds.x + JBUI.scale(8), bounds.y + bounds.height)
                val group = groups[pr.number]
                if (group != null && group.key in collapsed) showStackMenu(group.stack, prList, point) else showPrMenu(pr, point)
            }
        })
        stackList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = stackList.locationToIndex(e.point)
                if (e.clickCount == 1 && SwingUtilities.isLeftMouseButton(e) && index >= 0 && stackList.getCellBounds(index, index).contains(e.point))
                    stackList.selectedValue?.let(service::openStack)
            }
        })
        stackList.addMouseListener(object : com.intellij.ui.PopupHandler() {
            override fun invokePopup(component: Component, x: Int, y: Int) {
                val index = stackList.locationToIndex(Point(x, y))
                if (index < 0 || !stackList.getCellBounds(index, index).contains(x, y)) return stackList.clearSelection()
                stackList.selectedIndex = index
                showStackMenu(stacks.getElementAt(index), stackList, Point(x, y))
            }
        })
        stackList.inputMap.put(KeyStroke.getKeyStroke("shift F10"), "stackMenu")
        stackList.inputMap.put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_CONTEXT_MENU, 0), "stackMenu")
        stackList.actionMap.put("stackMenu", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) {
                val stack = stackList.selectedValue ?: return
                val bounds = stackList.getCellBounds(stackList.selectedIndex, stackList.selectedIndex)
                showStackMenu(stack, stackList, Point(bounds.x + JBUI.scale(8), bounds.y + bounds.height))
            }
        })
        stackList.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "overview")
        stackList.actionMap.put("overview", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { stackList.selectedValue?.let(service::openStack) }
        })
        unsubscribe = service.listen { state ->
            cancelToolbars.forEach { it.component.isVisible = state.busy }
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

    /** First-run guidance in the empty inbox, with a fix for each missing prerequisite and a retry. */
    private fun showSetup(issue: dev.prostacked.core.SetupIssue) {
        val link = com.intellij.ui.SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES
        prList.emptyText.clear()
        prList.emptyText.appendLine(issue.title, com.intellij.ui.SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES, null)
        prList.emptyText.appendLine(issue.detail, com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES, null)
        when (issue) {
            dev.prostacked.core.SetupIssue.GH_MISSING -> {
                prList.emptyText.appendLine("Install GitHub CLI", link) { com.intellij.ide.BrowserUtil.browse("https://cli.github.com") }
                prList.emptyText.appendLine("Set its path in Settings", link) {
                    com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(service.project, dev.prostacked.settings.ProStackedConfigurable::class.java)
                }
            }
            dev.prostacked.core.SetupIssue.SIGNED_OUT -> prList.emptyText.appendLine("Sign in with gh auth login…", link) {
                runCatching { SetupTerminal.signIn(service.project, projectRoot() ?: Path.of(System.getProperty("user.home")), service.runner, ::refreshNow) }
                    .onFailure { service.message(it.message ?: "Could not open the terminal. Run gh auth login, then refresh.") }
            }
            dev.prostacked.core.SetupIssue.NOT_GITHUB -> prList.emptyText.appendLine("How to add a GitHub remote", link) {
                com.intellij.ide.BrowserUtil.browse("https://docs.github.com/en/get-started/getting-started-with-git/managing-remote-repositories")
            }
        }
        prList.emptyText.appendLine("Retry", link) { refreshNow() }
    }

    fun refreshNow() {
        val active = service.tabs?.active() ?: service
        active.clearPickerCaches()
        if (service.state.repository == null) connectProject()
        else {
            active.refresh(filters.needsClosedPullRequests, includeStacks = true)
            if (active === service) service.tabs?.refreshVisibleChecks()
        }
    }

    private fun showPrMenu(pr: PullRequest, point: Point) {
        val stack = service.state.stacks.firstOrNull { stack -> stack.layers.any { it.pr == pr.number } }
        showContextMenu("ProStacked.Inbox", prList, point) {
            PullRequestMenu(pr.head, pr.url, { !service.state.busy }, { service.openReview(pr) },
                { service.canCheckoutPullRequest() }, { service.checkoutPullRequest(pr) }).addTo(this) {
                stack?.let { item(MenuText.OPEN_STACK, MenuIcons.Stack) { service.openStack(it, pr.head) } }
            }
        }
    }

    private fun showStackMenu(stack: PrStack, owner: JComponent, point: Point) = showContextMenu("ProStacked.InboxStack", owner, point) {
        item(MenuText.OPEN_STACK, MenuIcons.Stack) { service.openStack(stack) }
        separator()
        stackLinkItems(if (service.demo) null else service.state.stackBrowserUrl(stack),
            if (service.demo) emptyList() else service.state.stackPullRequestUrls(stack))
    }

    private fun statusBar(): JPanel = JPanel(BorderLayout()).apply strip@{
        border = JBUI.Borders.empty(2, 12, 2, 6)
        val label = JBLabel().apply {
            foreground = muted()
            font = JBFont.small()
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(e: MouseEvent) {
                    JBPopupFactory.getInstance().createMessage(service.state.message)
                        .showUnderneathOf(this@apply)
                }
            })
        }
        statusLabels.add(label)
        add(label)
        val cancel = ActionManager.getInstance().createActionToolbar("ProStacked.Status",
            DefaultActionGroup(ActionManager.getInstance().getAction("ProStacked.CancelOperation")), true).apply {
            targetComponent = this@strip
            component.isOpaque = false
            component.border = JBUI.Borders.empty()
            component.isVisible = false
        }
        cancelToolbars.add(cancel)
        add(cancel.component, BorderLayout.EAST)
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

    private fun checkedOption(text: String, selected: Boolean, enabled: Boolean = true, icon: Icon? = null, apply: (Boolean) -> Unit) =
        object : DumbAwareAction(text, null, icon ?: if (selected) AllIcons.Actions.Checked else null) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) = apply(!selected)
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled }
        }

    private fun filterPopup(name: String, anchor: JComponent): ListPopup {
        val group = DefaultActionGroup()
        fun option(text: String, selected: Boolean, icon: Icon? = null, apply: () -> PullRequestFilter) {
            group.add(checkedOption(text, selected, icon = icon) { applyFilters(apply()) })
        }
        // The anchor is showing, so avatars not yet cached repaint once loaded; most are already cached by the list.
        fun avatar(login: String, selected: Boolean) = checkedAvatar(selected, githubAvatar(login, service.avatarUrl(login), anchor))
        when (name) {
            "State" -> PullRequestState.entries.forEach { value -> option(value.label, filters.state == value) { filters.copy(state = value) } }
            "Review" -> PullRequestReview.entries.forEach { value -> option(value.label, filters.review == value) { filters.copy(review = value) } }
            "Sort" -> PullRequestSort.entries.forEach { value -> option(value.label, filters.sort == value) { filters.copy(sort = value) } }
            "Author" -> {
                option("Any author", filters.author == null, checkedAvatar(filters.author == null, null)) { filters.copy(author = null) }
                if (service.state.account.isNotBlank()) {
                    val me = service.state.account
                    option("Me ($me)", filters.author == me, avatar(me, filters.author == me)) { filters.copy(author = me) }
                }
                group.addSeparator()
                val values = service.state.pulls.map { it.author }
                    .filter(String::isNotBlank).distinct().sortedBy(String::lowercase)
                values.filter { it != service.state.account }.forEach { value ->
                    option(value, filters.author == value, avatar(value, filters.author == value)) { filters.copy(author = value) }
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
        preferences.setValue("$key.group", groupByStack, true)
        preferences.setValue("$key.type", type.name)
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
            groupByStack = preferences.getBoolean("$key.group", true)
            collapsed.clear()
            type = InboxType.entries.firstOrNull { it.name == preferences.getValue("$key.type") } ?: InboxType.ALL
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
        val stacksOnly = type == InboxType.STACKS
        val grouped = type.grouped(groupByStack)
        typeFilter.showValue(type.label.takeUnless { type == InboxType.ALL })
        grouping.isVisible = type == InboxType.ALL
        stackStatusFilter.isVisible = stacksOnly
        stackScopeFilter.isVisible = stacksOnly
        filterControls.values.forEach { it.isVisible = !stacksOnly }
        (lists.layout as CardLayout).show(lists, if (stacksOnly) "stacks" else "prs")
        grouping.showValue(if (grouped) "Stack" else null)
        val selected = prList.selectedValue?.number
        val stackSearch = Regex("""(?i)^stack\s*#?(\d+)$""").matchEntire(filters.query.trim())
        val filtered = if (type == InboxType.ALL && stackSearch != null) {
            val stack = state.stacks.firstOrNull { it.number == stackSearch.groupValues[1].toIntOrNull() }
            val members = stack?.layers.orEmpty().mapNotNull { it.pr }.toSet()
            filters.copy(query = "").apply(state.pulls, state.account).filter { it.number in members }
        } else filters.apply(state.pulls, state.account)
        val nextGroups = if (grouped && !stacksOnly) groupInbox(filtered, state.stacks)
            .flatMap { group -> group.visible.map { it.number to group } }.toMap() else emptyMap()
        val layoutChanged = nextGroups != groups
        groups = nextGroups
        val values = orderInbox(filtered, groups, collapsed)
        prList.fixedCellHeight = if (grouped) -1 else JBUI.scale(52)
        if (layoutChanged || prs.elements().toList() != values) {
            prs.clear(); values.forEach(prs::addElement)
            values.firstOrNull { it.number == selected }?.let { prList.setSelectedValue(it, false) }
        }
        when {
            state.busy -> prList.emptyText.text = dev.prostacked.ProStackedBundle.message("empty.prs.loading")
            state.setup != null -> showSetup(state.setup)
            state.repository == null -> prList.emptyText.setText(if (state.message.startsWith("No Git repository")) dev.prostacked.ProStackedBundle.message("empty.prs.noGit") else dev.prostacked.ProStackedBundle.message("empty.prs.notLoaded"))
                .withAction(prList, dev.prostacked.ProStackedBundle.message("empty.refresh"), "ProStacked.Refresh")
            state.pulls.isEmpty() -> prList.emptyText.setText(dev.prostacked.ProStackedBundle.message("empty.prs.none"))
                .withAction(prList, dev.prostacked.ProStackedBundle.message("empty.prs.create"), "ProStacked.NewPullRequest")
            else -> prList.emptyText.text = dev.prostacked.ProStackedBundle.message("empty.prs.filtered")
        }
        stackStatusFilter.showValue(stackStatus)
        stackScopeFilter.showValue(if (currentStackOnly) "Current stack" else null)
        val visibleStacks = filterStacks(state.stacks, search.text).filter { stack ->
            (!currentStackOnly || stack.layers.any { it.branch == state.branch }) &&
                (stackStatus == null || stackStatusBadges(stack, state.pulls, state.stackDetails).any { it.label == stackStatus })
        }
        if (state.stacks.isEmpty()) stackList.emptyText.setText(dev.prostacked.ProStackedBundle.message("empty.stacks.none")).withAction(stackList, dev.prostacked.ProStackedBundle.message("empty.stacks.create"), "ProStacked.NewStack")
        else stackList.emptyText.text = dev.prostacked.ProStackedBundle.message("empty.stacks.filtered")
        if (stacks.elements().toList() != visibleStacks) {
            val selectedStack = stackList.selectedValue
            stacks.clear(); visibleStacks.forEach(stacks::addElement)
            visibleStacks.firstOrNull { candidate -> selectedStack != null &&
                if (selectedStack.number != null) candidate.number == selectedStack.number
                else candidate.number == null && candidate.base == selectedStack.base &&
                    candidate.layers.map { it.branch } == selectedStack.layers.map { it.branch }
            }?.let { stackList.setSelectedValue(it, false) }
        }
        prList.repaint(); stackList.repaint() // The checked-out branch can change without changing the rows.
        pullRequestsPanel.revalidate()
    }
    override fun dispose() { automaticRefresh.dispose(); unsubscribe() }
}

/** Use the platform's focused/unfocused list selection colours and highlight the row under the mouse. */
internal open class SoftSelectionList<T>(model: ListModel<T>) : JBList<T>(model) {
    init {
        val hover = object : java.awt.event.MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = setHovered(locationToIndex(e.point).takeIf { it >= 0 && getCellBounds(it, it)?.contains(e.point) == true } ?: -1)
            override fun mouseExited(e: MouseEvent) = setHovered(-1)
        }
        addMouseListener(hover); addMouseMotionListener(hover)
    }
    private fun setHovered(index: Int) {
        val previous = getClientProperty(HOVERED_ROW) as? Int ?: -1
        if (previous == index) return
        putClientProperty(HOVERED_ROW, index)
        for (row in listOf(previous, index)) if (row in 0 until model.size) getCellBounds(row, row)?.let(::repaint)
    }
    override fun getSelectionBackground(): Color = UIUtil.getListSelectionBackground(hasFocus())
    override fun getSelectionForeground(): Color = UIUtil.getListSelectionForeground(hasFocus())
}

internal const val HOVERED_ROW = "ProStacked.hoveredRow"

/** Row background shared by list renderers: selection wins, then the platform hover colour. */
internal fun JList<*>.rowBackground(index: Int, selected: Boolean): Color = when {
    selected -> selectionBackground
    index >= 0 && getClientProperty(HOVERED_ROW) == index -> JBUI.CurrentTheme.List.Hover.background(hasFocus())
    else -> background
}

private fun listScrollPane(list: JList<*>) = JBScrollPane(list).apply {
    border = JBUI.Borders.empty()
    horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
}
private fun muted(): Color = ProStackedColors.mutedText
/** Keep all filters accessible when the user narrows the tool window. */
internal class FilterWrapLayout(private val initialWidth: Int = Int.MAX_VALUE, gap: Int = JBUI.scale(6), rowGap: Int = JBUI.scale(2)) : FlowLayout(LEFT, gap, rowGap) {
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
