package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import dev.prostacked.settings.ProStackedReviewSettings
import dev.prostacked.settings.ProStackedToolSettings
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

internal data class CreationFormState(
    val base: String?, val head: String?, val title: String, val body: String,
    val reviewers: Set<String>, val assignees: Set<String>, val labels: Set<String>,
)

internal class PullRequestCreationPanel(
    private val service: WorkspaceService,
    private val initialHead: String,
    private val selectHead: (String) -> Boolean,
    private val layer: LayerPullRequest? = null,
    private val created: (PullRequest) -> Unit,
) : JPanel(CardLayout()), Disposable {
    private val repository = requireNotNull(service.state.repository)
    private var initial: CreationFormState? = null
    private var options: PullCreationOptions? = null
    private var preview: PullCreationPreview? = null
    private var existingPull: PullRequest? = null
    private var duplicateChecked = false
    private var layerProblem: String? = null
    /** The stack layer this form publishes, unless other branches were selected since. */
    private fun currentLayer() = layer?.takeIf { it.head == head?.name && it.base == base?.name }
    private var displayed: CreationDiffPreview? = null
    private var lastPreviewedPath: String? = null
    private var base: CreationBranch? = null
    private var head: CreationBranch? = null
    private var disposed = false
    private val loading = PrOpeningPanel(
        back = null,
        cancel = service::cancel,
        retry = ::loadOptions,
    )
    private fun showLoading(base: String? = null, head: String? = null, error: String? = null) {
        loading.preparingCreation(base, head, error)
        (layout as CardLayout).show(this, "loading")
    }
    private fun showForm() = (layout as CardLayout).show(this, "form")

    private var popup: JBPopup? = null
    private val reviewers = mutableSetOf<String>()
    private val assignees = mutableSetOf<String>()
    private val labels = mutableSetOf<String>()
    private val baseLink = ActionLink("Choose base").apply { setDropDownLinkIcon(); autoHideOnDisable = false; addActionListener { branches(this, false) } }
    private val headLink = ActionLink("Choose head").apply { setDropDownLinkIcon(); autoHideOnDisable = false; addActionListener { branches(this, true) } }
    private val existingPullLink = ActionLink("").apply {
        autoHideOnDisable = false; isVisible = false
        addActionListener {
            existingPull?.takeIf { !service.state.busy }?.let { pr ->
                service.openReview(pr)
            }
        }
    }
    private val existingPullWarning = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
        isOpaque = false; isVisible = false
        add(JBLabel("A pull request already exists", AllIcons.General.Warning, SwingConstants.LEFT).apply {
            foreground = ProStackedColors.warningForeground
        })
        add(existingPullLink)
    }
    private val changedFileCount = JBLabel().apply { foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground() }
    private val commits = ActionLink("0 commits").apply {
        setDropDownLinkIcon()
        autoHideOnDisable = false
        toolTipText = "Choose a commit to preview, or show all branch changes"
        addActionListener { showCommits() }
    }
    private val commitSubject = JBLabel().apply { isVisible = false; putClientProperty("html.disable", true) }
    private val files = changedFilesTree(service.project, { repository.root }).apply { isRootVisible = false }
    // Wraps long titles instead of scrolling them out of view; line breaks are not allowed in a PR title.
    private val title = JBTextArea().apply {
        emptyText.text = "Pull request title"; accessibleContext.accessibleName = "Pull request title"
        isOpaque = false; border = JBUI.Borders.empty(4, 0)
        lineWrap = true; wrapStyleWord = true
        font = JBFont.label().biggerOn(1f).asBold()
        (document as javax.swing.text.AbstractDocument).documentFilter = SingleLineFilter
        setFocusTraversalKeys(java.awt.KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null)
        setFocusTraversalKeys(java.awt.KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null)
        inputMap.put(KeyStroke.getKeyStroke("ENTER"), "focusDescription")
        actionMap.put("focusDescription", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) = transferFocus() })
    }
    private val description = JBTextArea(4, 0).apply {
        lineWrap = true; wrapStyleWord = true; font = JBFont.label()
        isOpaque = false; border = JBUI.Borders.empty(4, 0)
        emptyText.text = "Description"; accessibleContext.accessibleName = "Pull request description"
    }
    private val generate = JButton(ProStackedIcons.FeedbackAi).apply {
        toolTipText = "Generate a description with your selected AI provider"; accessibleContext.accessibleName = "Generate PR description"
        isOpaque = false; isContentAreaFilled = false; isBorderPainted = false
        margin = JBUI.emptyInsets(); border = JBUI.Borders.empty(4)
        preferredSize = JBUI.size(28, 28)
        horizontalAlignment = SwingConstants.CENTER; verticalAlignment = SwingConstants.CENTER
        addActionListener { generateDescription() }
    }
    private val reviewerLink = ActionLink("No reviewers").apply { addActionListener { metadata(this, "Reviewers", options?.reviewers.orEmpty(), reviewers) } }
    private val assigneeLink = ActionLink("Unassigned").apply { addActionListener { metadata(this, "Assignees", options?.assignees.orEmpty(), assignees) } }
    private val labelLink = ActionLink("No labels").apply { addActionListener { metadata(this, "Labels", options?.labels.orEmpty(), labels) } }
    private val createAction = object : AbstractAction("Create Pull Request") {
        override fun actionPerformed(e: java.awt.event.ActionEvent) = create(false)
    }
    private val createDraftAction = object : AbstractAction("Create Draft Pull Request") {
        override fun actionPerformed(e: java.awt.event.ActionEvent) = create(true)
    }
    private val create = JBOptionButton(createAction, arrayOf(createDraftAction)).apply {
        putClientProperty(com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.DEFAULT_STYLE_KEY, true)
        optionTooltipText = "Choose how to create the pull request"
    }
    private val retry = ActionLink("Refresh").apply { addActionListener { loadOptions() } }
    private val status = JBTextArea().apply {
        isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true; border = JBUI.Borders.empty()
        font = JBFont.medium(); foreground = UIUtil.getContextHelpForeground()
    }
    private val progress = JBLabel()
    private val cancel = ActionLink("Cancel").apply { addActionListener { service.cancel() } }
    private val unsubscribe: () -> Unit

    init {
        val editor = JPanel(BorderLayout()).apply { border = JBUI.Borders.empty(10, 12) }
        add(loading, "loading")
        add(editor, "form")
        editor.add(JPanel(VerticalLayout(JBUI.scale(10))).apply {
            isOpaque = false; border = JBUI.Borders.emptyBottom(10)
            add(CreationBranchRow(baseLink, headLink))
            add(existingPullWarning)
            add(JPanel(BorderLayout()).apply {
                isOpaque = false
                add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
                    isOpaque = false
                    add(JBLabel("Changes from").apply { font = JBFont.label().asBold(); border = JBUI.Borders.emptyRight(5) })
                    add(commits)
                })
                add(changedFileCount, BorderLayout.EAST)
            })
            add(commitSubject)
        }, BorderLayout.NORTH)
        // The description takes the space left between the title and the metadata rows.
        val form = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            border = JBUI.Borders.emptyTop(12); isOpaque = false
            add(title, BorderLayout.NORTH)
            add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(JBScrollPane(description).apply {
                    border = JBUI.Borders.empty(); isOpaque = false; viewport.isOpaque = false
                    horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
                })
                add(JPanel(BorderLayout()).apply {
                    isOpaque = false; add(generate, BorderLayout.NORTH)
                }, BorderLayout.EAST)
            })
            add(JPanel(VerticalLayout(0)).apply {
                isOpaque = false
                add(JSeparator()); add(metadataRow("Reviewers", reviewerLink)); add(metadataRow("Assignees", assigneeLink)); add(metadataRow("Labels", labelLink))
            }, BorderLayout.SOUTH)
        }
        editor.add(com.intellij.ui.OnePixelSplitter(true, 0.5f).apply {
            firstComponent = JBScrollPane(files).apply { border = JBUI.Borders.empty(); minimumSize = JBUI.size(50, 85) }
            secondComponent = form.apply { minimumSize = JBUI.size(50, 210) }
            border = JBUI.Borders.empty()
        })
        editor.add(JPanel(VerticalLayout(JBUI.scale(8))).apply {
            isOpaque = false; border = JBUI.Borders.emptyTop(10)
            add(JSeparator())
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply { isOpaque = false; add(progress, BorderLayout.WEST); add(status); add(cancel, BorderLayout.EAST) })
            add(JPanel(BorderLayout()).apply { isOpaque = false; add(create, BorderLayout.WEST); add(retry, BorderLayout.EAST) })
        }, BorderLayout.SOUTH)
        title.document.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) = refreshControls() })
        files.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 2) openFile()
            }
        })
        files.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "previewFile")
        files.actionMap.put("previewFile", object : AbstractAction() { override fun actionPerformed(e: java.awt.event.ActionEvent) = openFile() })
        unsubscribe = service.listen { if (!disposed) refreshControls() }
        showLoading()
        SwingUtilities.invokeLater { if (!disposed) loadOptions() }
    }

    private fun formState() = CreationFormState(base?.name, head?.name, title.text, description.text,
        reviewers.toSet(), assignees.toSet(), labels.toSet())

    fun hasUnsavedChanges() = initial?.let { it != formState() } == true

    private fun metadataRow(label: String, link: ActionLink) = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
        isOpaque = false; border = JBUI.Borders.empty(4, 0)
        add(JBLabel(label).apply { preferredSize = JBUI.size(75, preferredSize.height); foreground = UIUtil.getContextHelpForeground() }, BorderLayout.WEST)
        add(link.apply { icon = AllIcons.Actions.Edit; horizontalAlignment = SwingConstants.LEFT })
    }
    private fun current(repo: Repository) = !disposed && service.state.repository == repo
    private fun loadOptions() {
        val repo = repository
        if (service.state.busy) return
        showLoading()
        duplicateChecked = false; existingPull = null
        val account = service.state.account
        service.task("Loading pull request options", { token ->
            if (service.demo) demoCreationOptions() else service.pullCreation(repo).options(account, token)
        }, failed = { error ->
            if (current(repo)) showLoading(error = error.message ?: "Could not load pull request options. Retry or return to the PR list.")
        }) { result ->
            if (!current(repo)) return@task
            options = result
            val requestedBase = base?.name ?: layer?.base
            if (layer != null && base == null && result.bases.none { it.name == layer.base }) {
                showLoading(error = "${layer.base} isn't on GitHub yet. Publish it first, then retry.")
                return@task
            }
            base = result.bases.firstOrNull { it.name == requestedBase } ?: result.bases.firstOrNull { it.name == result.defaultBase } ?: result.bases.firstOrNull()
            val requested = head?.name ?: initialHead
            val candidate = result.heads.firstOrNull { it.name == requested }
                ?: result.heads.firstOrNull { it.name != base?.name }
            head = candidate?.takeIf { selectHead(it.name) }
            if (initial == null) {
                title.text = head?.name?.substringAfterLast('/')?.replace('-', ' ').orEmpty()
                initial = formState()
            }
            loadPreview()
        }
    }
    private fun loadPreview() {
        val repo = repository
        val b = base; val h = head
        preview = null; displayed = null; lastPreviewedPath = null
        existingPull = null; duplicateChecked = false; layerProblem = null
        files.model = DefaultTreeModel(changedFilesRoot(emptyList())); refreshControls()
        if (b == null || h == null || b.name == h.name) {
            showForm()
            return
        }
        showLoading(b.name, h.name)
        val demoPulls = service.state.pulls
        val stackLayer = currentLayer()
        service.task("Checking branches and existing pull requests", { token ->
            val existing = if (service.demo) existingOpenPullRequest(demoPulls, repo.slug, h.name, b.name)
                else service.pullCreation(repo).existing(h.name, b.name, token)
            val comparison = if (existing != null) null else if (service.demo) demoCreationPreview(b, h)
                else service.pullCreation(repo).preview(b, h, token)
            val problem = stackLayer?.takeUnless { service.demo }?.let { service.pullCreation(repo).layerProblem(it, token) }
            Triple(existing, comparison, problem)
        }, failed = { error ->
            if (current(repo) && base == b && head == h) {
                showForm()
                status.text = error.message ?: "Could not compare branches. Refresh to retry."
            }
        }) { (existing, comparison, problem) ->
            if (!current(repo) || base != b || head != h) return@task
            existingPull = existing; duplicateChecked = true; preview = comparison; layerProblem = problem
            if (comparison != null) showComparison(comparison.allChanges()) else refreshControls()
            showForm()
        }
    }
    private fun refreshControls() {
        val state = service.state; val busy = state.busy
        baseLink.text = base?.name ?: "Choose base"; headLink.text = head?.name ?: "Choose head"
        baseLink.toolTipText = "Base branch: ${base?.name.orEmpty()}"; headLink.toolTipText = "Head branch: ${head?.name.orEmpty()}"
        baseLink.accessibleContext.accessibleName = baseLink.toolTipText; headLink.accessibleContext.accessibleName = headLink.toolTipText
        val fileCount = displayed?.files?.size ?: 0
        changedFileCount.text = "$fileCount ${if (fileCount == 1) "file" else "files"}"
        val count = preview?.commits?.size ?: 0
        val selected = displayed?.commit
        commits.text = selected?.shortSha ?: "$count ${if (count == 1) "commit" else "commits"}"
        commits.isEnabled = !busy && preview != null
        commitSubject.text = selected?.subject.orEmpty(); commitSubject.toolTipText = selected?.subject; commitSubject.isVisible = selected != null
        for (control in listOf(baseLink, headLink, reviewerLink, assigneeLink, labelLink)) control.isEnabled = !busy && options != null
        retry.isEnabled = !busy
        title.isEditable = !busy; description.isEditable = !busy
        progress.icon = if (busy) AnimatedIcon.Default.INSTANCE else null; progress.isVisible = busy; cancel.isVisible = busy
        generate.isEnabled = !busy && preview?.files?.isNotEmpty() == true
        generate.isVisible = state.aiEnabled
        generate.icon = if (busy && state.message == "Generating PR description") AnimatedIcon.Default.INSTANCE else ProStackedIcons.FeedbackAi
        val request = request()
        val problem = request?.let { runCatching { it.validate() }.exceptionOrNull()?.message }
        existingPullLink.text = existingPull?.let { "#${it.number}" }.orEmpty()
        existingPullLink.toolTipText = existingPull?.let { "Open PR #${it.number}: ${it.head} → ${it.base}" }
        existingPullWarning.isVisible = existingPull != null; existingPullLink.isVisible = existingPull != null; existingPullLink.isEnabled = !busy
        create.isEnabled = !busy && !state.offline && duplicateChecked && existingPull == null && layerProblem == null && request != null && problem == null
        createAction.isEnabled = create.isEnabled
        createDraftAction.isEnabled = create.isEnabled
        create.text = if (busy && state.message == "Creating pull request") "Creating…" else "Create Pull Request"
        create.icon = if (busy && state.message == "Creating pull request") AnimatedIcon.Default.INSTANCE else null
        status.text = when {
            busy -> "${state.message}…"
            options != null && (base == null || head == null) -> "No branches available. Create or fetch a branch, then refresh."
            base != null && base?.name == head?.name -> "Choose different base and head branches."
            existingPull != null -> "Open the existing pull request above, or select different branches."
            !duplicateChecked -> "Could not verify whether a pull request already exists. Refresh to retry."
            layerProblem != null -> layerProblem
            problem != null -> problem
            options == null || preview == null -> state.message
            selected != null -> "Previewing ${selected.shortSha}. The PR will include all changes between the selected branches."
            else -> "Committed changes only. Create pushes the selected head branch" +
                (currentLayer()?.let { " and adds the pull request to ${it.stack.number?.let { n -> "Stack #$n" } ?: "its stack"}." } ?: ".") + if (options!!.warnings.isNotEmpty()) " Some picker options could not be loaded; refresh to retry." else ""
        }
        status.toolTipText = options?.warnings?.joinToString("\n")?.takeIf(String::isNotBlank)
        fun selection(link: ActionLink, candidates: List<CreationOption>, chosen: Set<String>, empty: String) {
            val selected = candidates.filter { it.selectionKey() in chosen }
            link.text = if (selected.isEmpty()) empty else selected.joinToString(", ") { it.label }
            link.toolTipText = link.text
            link.icon = avatarStack(selected.filter { it.person || it.team }.mapNotNull { personIcon(it.id, it.avatarUrl, it.team, link) })
        }
        selection(reviewerLink, options?.reviewers.orEmpty(), reviewers, "No reviewers")
        selection(assigneeLink, options?.assignees.orEmpty(), assignees, "Unassigned")
        selection(labelLink, options?.labels.orEmpty(), labels, "No labels")
    }
    private fun picker(anchor: JComponent, caption: String, choices: List<CreationOption>, selected: Set<String>, multiple: Boolean, apply: (Set<String>) -> Unit) {
        popup?.cancel()
        val panel = CreationPickerPanel(choices, selected, multiple, apply) { popup?.cancel() }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel.search.textEditor)
            .setTitle(caption).setRequestFocus(true).setFocusable(true).setCancelOnClickOutside(true).createPopup().also {
                Disposer.register(service.project, it); it.showUnderneathOf(anchor)
            }
    }
    private fun branches(anchor: JComponent, isHead: Boolean) {
        popup?.cancel()
        val choices = (if (isHead) options?.heads else options?.bases).orEmpty()
        val pinned = if (isHead) options?.current else options?.defaultBase
        val step = branchPopupStep(if (isHead) "Head branch" else "Base branch", choices, if (isHead) head else base,
            pinned, if (isHead) "current" else "default") { branch ->
            if (isHead && !selectHead(branch.name)) return@branchPopupStep
            if (isHead) head = branch else base = branch
            loadPreview()
        }
        popup = JBPopupFactory.getInstance().createListPopup(step).also {
            (it as? com.intellij.ui.popup.AbstractPopup)?.apply { setSpeedSearchAlwaysShown(); setSpeedSearchEmptyText("Search branches") }
            Disposer.register(service.project, it); it.showUnderneathOf(anchor)
        }
    }
    private fun metadata(anchor: JComponent, name: String, choices: List<CreationOption>, chosen: MutableSet<String>) {
        picker(anchor, name, choices, chosen, true) { chosen.clear(); chosen.addAll(it); refreshControls() }
    }
    private fun request(asDraft: Boolean = false): PullCreationRequest? = preview?.let { p ->
        PullCreationRequest(p, title.text, description.text, asDraft,
            options?.reviewers.orEmpty().filter { it.selectionKey() in reviewers },
            options?.assignees.orEmpty().filter { it.selectionKey() in assignees }.map { it.id },
            options?.labels.orEmpty().filter { it.selectionKey() in labels }.map { it.id })
    }
    private fun create(asDraft: Boolean) {
        val repo = repository; val request = request(asDraft) ?: return
        if (!create.isEnabled) return
        service.createPullRequest(repo, request, created, currentLayer()) { existing ->
            if (current(repo) && head?.name == request.preview.head.name && base?.name == request.preview.base.name) {
                existingPull = existing; duplicateChecked = true; refreshControls()
            }
        }
    }
    private fun generateDescription() {
        val repo = repository; val comparison = preview ?: return
        val provider = service.requireAi() ?: return
        if (description.text.isNotBlank() && !confirm(service.project, "Generate description", "Replace the current description with an AI-generated draft?", "Generate")) return
        val tools = ProStackedToolSettings.get().state
        val aiOptions = tools.options(provider).copy()
        val preferences = ProStackedReviewSettings.get(service.project).state.copy()
        val heading = title.text
        val excluded = dev.prostacked.settings.RepositoryReviewSettings.get().excluded(repo.slug)
        service.aiTask("Generating PR description", { token ->
            if (service.demo) "## Summary\n- Update ${comparison.head.name} based on ${comparison.commits.size} commits.\n\n## Testing\n- Not verified (demo)."
            else service.pullCreation(repo).description(comparison, heading, provider, aiOptions, preferences, token,
                RepositoryGuidance(excluded = excluded))
        }) { generated -> if (current(repo) && preview == comparison) { description.text = generated; refreshControls() } }
    }
    private fun showCommits() {
        val comparison = preview ?: return
        if (service.state.busy) return
        popup?.cancel()
        popup = CommitPopupStep(comparison.commits, displayed?.commit?.sha, ::selectCommit)
            .show(service.project, commits)
    }
    private fun selectCommit(commit: CreationCommit?) {
        val repo = repository; val comparison = preview ?: return
        if (commit == null) { showComparison(comparison.allChanges()); return }
        service.read("Loading commit ${commit.shortSha}", { token ->
            if (service.demo) {
                val index = comparison.commits.indexOf(commit)
                CreationDiffPreview("${commit.shortSha}-parent", commit.sha, comparison.files.filterIndexed { i, _ -> i == index }, commit)
            } else service.pullCreation(repo).commitPreview(comparison, commit.sha, token)
        }) { result -> if (current(repo) && preview === comparison) showComparison(result) }
    }
    private fun showComparison(comparison: CreationDiffPreview) {
        displayed = comparison
        files.model = DefaultTreeModel(changedFilesRoot(comparison.files))
        var row = 0; while (row < files.rowCount) { files.expandRow(row); row++ }
        refreshControls()
        if (lastPreviewedPath != null) {
            val file = comparison.files.firstOrNull { it.path == lastPreviewedPath } ?: comparison.files.firstOrNull()
            if (file != null) {
                val root = files.model.root as DefaultMutableTreeNode
                root.depthFirstEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>()
                    .firstOrNull { (it.userObject as? FileTreeEntry)?.file?.path == file.path }?.let { node ->
                        files.selectionPath = javax.swing.tree.TreePath(node.path)
                    }
                openFile(file)
            }
            else com.intellij.diff.DiffManager.getInstance().showDiff(service.project,
                com.intellij.diff.requests.MessageDiffRequest("New PR comparison", "No file changes in ${comparison.commit?.shortSha ?: "this comparison"}."))
        }
    }
    private fun openFile() {
        val file = ((files.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? FileTreeEntry)?.file ?: return
        openFile(file)
    }
    private fun openFile(file: ChangedFile) {
        val repo = repository; val comparison = displayed ?: return; val full = preview ?: return
        service.read("Loading comparison diff", { token ->
            if (service.demo) "// Before\n" to "// ${file.path}\n// Proposed change\n"
            else service.pullCreation(repo).let { it.fileContent(comparison, file, true, token) to it.fileContent(comparison, file, false, token) }
        }) { (before, after) ->
            if (!current(repo) || displayed !== comparison) return@read
            lastPreviewedPath = file.path
            val factory = com.intellij.diff.DiffContentFactory.getInstance()
            val type = com.intellij.openapi.fileTypes.FileTypeManager.getInstance().getFileTypeByFileName(file.path)
            val request = com.intellij.diff.requests.SimpleDiffRequest("New PR: ${file.path}", factory.create(before, type), factory.create(after, type),
                if (comparison.commit == null) full.base.name else comparison.beforeSha?.take(7) ?: "Empty tree",
                comparison.commit?.shortSha ?: full.head.name)
            request.putUserData(com.intellij.diff.util.DiffUserDataKeys.FORCE_READ_ONLY, true)
            com.intellij.diff.DiffManager.getInstance().showDiff(service.project, request)
        }
    }
    override fun dispose() { disposed = true; popup?.cancel(); unsubscribe() }
}

internal fun demoCreationOptions(): PullCreationOptions {
    val now = System.currentTimeMillis() / 1000
    val branches = listOf("feature/signup" to 2 * 3600L, "feature/auth-api" to 26 * 3600L, "feature/database" to 3 * 86400L, "main" to 5 * 86400L)
        .map { (name, age) -> CreationBranch(name, "refs/heads/$name", true, now - age) }
    return PullCreationOptions(branches, branches.pinned("main") { it.name }, "main", listOf(CreationOption("alex", "@alex"), CreationOption("sam", "@sam"), CreationOption("engineering", "acme/engineering · Team", true)),
        listOf(CreationOption("you", "@you"), CreationOption("alex", "@alex"), CreationOption("sam", "@sam")),
        listOf(CreationOption("bug", "bug", color = "d73a4a"), CreationOption("enhancement", "enhancement", color = "a2eeef"), CreationOption("documentation", "documentation", color = "0075ca")))
}
internal fun demoCreationPreview(base: CreationBranch, head: CreationBranch) = PullCreationPreview(base, head, "base", "head", "base",
    listOf(CreationCommit("a1b2c3d", "Add input validation", "Alex", "2026-12-10T10:00:00Z"),
        CreationCommit("b2c3d4e", "Cover invalid inputs", "Alex", "2026-12-10T11:00:00Z")),
    listOf(ChangedFile("src/AuthService.cs", null, "modified", 12, 3, null), ChangedFile("tests/AuthServiceTests.cs", null, "added", 25, 0, null)))

internal object SingleLineFilter : javax.swing.text.DocumentFilter() {
    private fun flat(text: String?) = text?.replace(Regex("\\s*[\\r\\n]+\\s*"), " ")
    override fun insertString(fb: FilterBypass, offset: Int, text: String?, attrs: javax.swing.text.AttributeSet?) =
        super.insertString(fb, offset, flat(text), attrs)
    override fun replace(fb: FilterBypass, offset: Int, length: Int, text: String?, attrs: javax.swing.text.AttributeSet?) =
        super.replace(fb, offset, length, flat(text), attrs)
}

/** Native list popup for branch choice: hover, speed-search filtering and keyboard navigation come from the platform. */
internal fun branchPopupStep(title: String, choices: List<CreationBranch>, current: CreationBranch?, pinned: String? = null,
                             pinnedTag: String = "", chosen: (CreationBranch) -> Unit): com.intellij.openapi.ui.popup.ListPopupStepEx<CreationBranch> =
    object : com.intellij.openapi.ui.popup.util.BaseListPopupStep<CreationBranch>(title, choices),
        com.intellij.openapi.ui.popup.ListPopupStepEx<CreationBranch> {
        override fun getTextFor(value: CreationBranch) = value.name
        override fun getIconFor(value: CreationBranch): Icon = AllIcons.Vcs.Branch
        override fun isSpeedSearchEnabled() = true
        override fun getDefaultOptionIndex() = choices.indexOfFirst { it.ref == current?.ref }.coerceAtLeast(0)
        override fun onChosen(selectedValue: CreationBranch, finalChoice: Boolean) = doFinalStep { chosen(selectedValue) }
        override fun getSecondaryTextFor(value: CreationBranch): String? = branchSecondaryText(value.name, value.updated, pinned, pinnedTag)
        override fun getTooltipTextFor(value: CreationBranch): String? = value.updated.takeIf { it > 0 }?.let { "Last activity " + exactDate(it * 1000) }
        override fun setEmptyText(emptyText: com.intellij.util.ui.StatusText) { emptyText.text = "No matching branches" }
    }

/** "current"/"default" for the pinned branch, otherwise a relative date such as "2 hours ago". */
internal fun branchSecondaryText(name: String, updated: Long, pinned: String?, pinnedTag: String, now: Long = System.currentTimeMillis()): String? =
    if (name == pinned && pinnedTag.isNotEmpty()) pinnedTag else updated.takeIf { it > 0 }?.let { relativeDate(it * 1000, now) }
