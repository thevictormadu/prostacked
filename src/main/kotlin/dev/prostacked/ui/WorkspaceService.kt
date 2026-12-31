package dev.prostacked.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.text.StringUtil
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.util.messages.Topic
import dev.prostacked.core.*
import git4idea.repo.GitRepositoryManager
import kotlinx.coroutines.*
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities

internal data class SuggestionKey(val commentId: Long, val index: Int)

private const val AI_OFFERED = "prostacked.ai.offered"
internal const val AI_OFF = "Choose an AI provider in Settings → Tools → ProStacked → AI Provider to turn on AI features."

internal data class WorkspaceState(
    val repository: Repository? = null, val account: String = "", val pulls: List<PullRequest> = emptyList(),
    val stacks: List<PrStack> = emptyList(), val snapshot: ReviewSnapshot? = null, val stack: PrStack? = null,
    val worktrees: List<PrWorktree> = emptyList(),
    val branch: String = "", val busy: Boolean = false, val message: String = "Choose a repository, then refresh.",
    val assessments: Map<String, Assessment> = emptyMap(), val revision: Int = 0, val offline: Boolean = false,
    val showChecks: Boolean = false, val reviewDetails: Boolean = false, val selectedDiffPath: String? = null,
    val discussionDraft: String? = null, val showDrafts: Boolean = false, val stackOrigin: PrStack? = null, val stackSelection: String? = null,
    val inspection: CommitInspection? = null,
    val reviewCommentTarget: ReviewCommentTarget? = null,
    val aiReviewRunning: Boolean = false, val activeAiProvider: AiProvider? = null,
    val openingPr: PullRequest? = null,
    val generatingReplyThread: String? = null, val analyzingThread: String? = null, val fixingThread: String? = null,
    val committingSuggestion: SuggestionKey? = null,
    val activeFixThreads: Set<String> = emptySet(),
    val activeFixProviders: Map<String, AiProvider> = emptyMap(),
    /** Fix sessions whose AI seems to need the user. */
    val waitingFixThreads: Set<String> = emptySet(),
    val attachingContext: Boolean = false,
    val feedbackFixStatus: Map<String, String> = emptyMap(),
    val pausedConflict: ResolutionPlan? = null,
    val stackDetails: StackDetails? = null, val stackDetailsError: String? = null,
    val operationLabel: String? = null, val operationKind: OperationKind? = null, val stackFeedback: StackOperationFeedback? = null,
    val setup: SetupIssue? = null,
    /** False until a provider is chosen in settings; AI actions are hidden while off. */
    val aiEnabled: Boolean = false,
)

@Service(Service.Level.PROJECT)
internal class WorkspaceHost(project: Project) : Disposable {
    val home = WorkspaceService(project)
    /** Set while the tool window content exists; registered actions use it to reach the inbox. */
    var browser: BrowserPanel? = null
    var schedule: RefreshSchedule? = null
    override fun dispose() = home.dispose()
}

internal fun WorkspaceState.withCreatedPull(pr: PullRequest) =
    copy(pulls = listOf(pr) + pulls.filterNot { it.number == pr.number })

internal class WorkspaceService(val project: Project, private val home: WorkspaceService? = null) : Disposable {
    var tabs: WorkspaceTabs? = home?.tabs
    private var disposed = false
    val demo = isDemoProject(project.basePath)
    val runner = ProcessRunner { dev.prostacked.settings.ProStackedToolSettings.get().state.overrides() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArrayList<(WorkspaceState) -> Unit>()
    private var cancellation = Cancellation()
    @Volatile var state: WorkspaceState = (home?.state?.tabInitialState() ?: WorkspaceState()).copy(aiEnabled = aiProvider() != null); private set
    private val aiSettings = com.intellij.openapi.application.ApplicationManager.getApplication().messageBus.connect().apply {
        subscribe(dev.prostacked.settings.AiSettingsListener.TOPIC, dev.prostacked.settings.AiSettingsListener {
            change { it.copy(aiEnabled = aiProvider() != null) }
        })
    }
    val dataDir: Path = Path.of(PathManager.getSystemPath(), "prostacked", if (demo) "demo" else "live")
    private val cache: WorkspaceCache = home?.cache ?: WorkspaceCache(dataDir.resolve("workspaces"))
    val reviewActions by lazy { WorkspaceActions(this) }
    val progress: ReviewProgressStore = home?.progress ?: ReviewProgressStore(dataDir.resolve("review-progress"))
    fun session(pr: PullRequest = requireNotNull(state.snapshot).pr): ReviewSession {
        val repo = requireNotNull(state.repository)
        return ReviewSession(repo.root.toString(), repo.slug, state.account, pr.number)
    }
    fun showDrafts() {
        tabs?.select(this)
        com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow("ProStacked")?.show()
        change { it.copy(showDrafts = true, reviewDetails = true) }
        val snapshot = state.snapshot ?: return
        currentDrafts(snapshot, drafts()).firstOrNull {
            !needsReviewRecheck(it, snapshot) && draftTarget(snapshot, it)?.path in snapshot.files.map { file -> file.path }
        }?.let(::navigateDraft)
    }
    val store: ReviewStore = home?.store ?: ReviewStore(dataDir.resolve("drafts"))
    private val editorFiles = mutableMapOf<ReviewTabKey, ReviewVirtualFile>()
    private val demoViewedFiles: MutableMap<Int, MutableSet<String>> = home?.demoViewedFiles ?: mutableMapOf()
    private var demoRecoveryPaused = true
    fun finishDemoRebase(stack: PrStack) {
        if (demo && stack == DemoData.pausedStack) { demoRecoveryPaused = false; refreshStackDetails(stack) }
    }
    private var initialized = false
    private var backgroundRefresh: Cancellation? = null
    private val pickerMetadata = PickerCache<String, com.google.gson.JsonElement>(5 * 60_000L)
    private val reviewerLists = PickerCache<String, ReviewerDirectory>(60_000L)
    private fun reviewerKey(repo: Repository, pr: PullRequest) = "${repo.root}:${repo.slug}:${state.account}:${pr.number}:${pr.author}"
    fun cachedReviewers(repo: Repository, pr: PullRequest) = reviewerLists.peek(reviewerKey(repo, pr))
    fun reviewersFresh(repo: Repository, pr: PullRequest) = reviewerLists.fresh(reviewerKey(repo, pr))
    fun clearPickerCaches() { pickerMetadata.clear(); reviewerLists.clear() }
    fun github(repo: Repository = requireNotNull(state.repository)): GitHubGateway {
        val account = state.account
        return object : GitHubGateway(repo.root, runner) {
            override fun api(endpoint: String, method: String, body: com.google.gson.JsonObject?): com.google.gson.JsonElement {
                val cacheable = method == "GET" && endpoint.substringBefore('?') in listOf(
                    "repos/${repo.slug}/collaborators", "repos/${repo.slug}/teams",
                    "repos/${repo.slug}/assignees", "repos/${repo.slug}/labels")
                return if (cacheable) pickerMetadata.getOrLoad("${repo.root}:${repo.slug}:$account:$endpoint") {
                    super.api(endpoint, method, body)
                }.deepCopy() else super.api(endpoint, method, body)
            }
        }
    }
    fun git(repo: Repository = requireNotNull(state.repository)) = GitWorkspace(repo.root, runner)
    fun stackGateway(repo: Repository = requireNotNull(state.repository)) = StackGateway(repo, runner, github(repo))
    private fun key(root: Path) = MessageDigest.getInstance("SHA-256").digest(root.toString().toByteArray()).joinToString("") { "%02x".format(it) }
    private fun aiRunner(repo: Repository, selection: AiActionOptions? = null, stack: StackContext? = null): CopilotRunner {
        val tools = dev.prostacked.settings.ProStackedToolSettings.get().state
        val provider = selection?.provider ?: aiProvider() ?: error(AI_OFF)
        val options = tools.options(provider)
        return CopilotRunner(repo.root, runner, dataDir.resolve("fixes/${key(repo.root)}.json"),
            dev.prostacked.settings.ProStackedReviewSettings.get(project).state.copy(),
            options.copy(model = selection?.model ?: options.model), provider = provider,
            additionalContext = listOfNotNull(selection?.stackInstructions, selection?.instructions).filter(String::isNotBlank).joinToString("\n\n"), strictScope = selection?.strictScope == true,
            attachments = selection?.attachments.orEmpty().map { ReviewAttachment.read(Path.of(it)) }, stack = stack,
            guidance = RepositoryGuidance(repo.remote, selection?.trunk, selection?.excludedInstructionFiles.orEmpty(), selection?.repositoryInstructions.orEmpty()))
    }
    /** The stack the open PR belongs to, when it has other layers worth checking. */
    private fun reviewedStack(pr: PullRequest): PrStack? = (state.stacks + listOfNotNull(state.stackOrigin))
        .firstOrNull { stack -> stack.layers.size > 1 && stack.layers.any { it.pr == pr.number } }
    private fun stackContext(repo: Repository, pr: PullRequest, selection: AiActionOptions, stack: PrStack?, pulls: List<PullRequest>, token: Cancellation): StackContext? {
        if (!selection.checkStack || stack == null) return null
        message("Reading the other layers in this stack…")
        return loadStackContext(git(repo), repo, stack, pr, pulls, token)
    }
    fun roots(): List<Path> = GitRepositoryManager.getInstance(project).repositories.map { Path.of(it.root.path) }
        .ifEmpty { listOfNotNull(project.basePath?.let(Path::of)) }
    fun listen(listener: (WorkspaceState) -> Unit): () -> Unit { listeners.add(listener); listener(state); return { listeners.remove(listener) } }
    private fun edt(block: () -> Unit) { if (disposed) return; if (SwingUtilities.isEventDispatchThread()) block() else ApplicationManager.getApplication().invokeLater { if (!disposed && !project.isDisposed) block() } }
    fun change(transform: (WorkspaceState) -> WorkspaceState): Unit = edt {
        val previous = state
        state = transform(previous).validateInspection(previous)
        if (home != null && state.repository == home.state.repository && state.account == home.state.account) {
            val next = home.state.withRepositoryChanges(previous, state)
            if (next != home.state) home.change { next }
        }
        listeners.forEach { it(state) }
    }
    fun updateRepository(before: WorkspaceState, after: WorkspaceState) {
        val updated = state.withRepositoryChanges(before, after)
        if (updated == state) return
        state = updated
        listeners.forEach { it(state) }
    }
    @Volatile private var stackTerminal: StackOperationTerminal? = null
    /** A GitHub avatar URL already seen for [login] in loaded PRs, comments or reviews. */
    fun avatarUrl(login: String): String? = state.let { s ->
        s.pulls.firstOrNull { it.author.equals(login, true) && it.avatarUrl != null }?.avatarUrl
            ?: s.snapshot?.let { snap ->
                (snap.conversation + snap.threads.flatMap { it.comments }).firstOrNull { it.author.equals(login, true) && it.avatarUrl != null }?.avatarUrl
                    ?: snap.reviewerStatuses?.firstOrNull { it.author.equals(login, true) && it.avatarUrl != null }?.avatarUrl
                    ?: snap.pr.avatarUrl.takeIf { snap.pr.author.equals(login, true) }
            }
    }
    fun message(text: String) {
        stackTerminal?.append(text)
        change { it.copy(message = text) }
    }
    fun attachReviewContext(repo: Repository, pr: Int, path: Path) {
        runTask("Attaching AI review context", OperationKind.GENERAL, { token ->
            ReviewAttachment.read(path).also { token.check() }
        }, attachingContext = true) { attachment ->
            dev.prostacked.settings.ReviewContextSettings.get(project).set(repo.slug, pr, attachment.path.toString())
            val detail = "${attachment.name} attached to ${repo.slug} #$pr. It will be included in subsequent AI requests."
            message(detail)
            notify("AI context attached", detail, NotificationType.INFORMATION)
        }
    }
    /** The provider chosen in settings; null means AI is off. The demo always has AI so its features can be shown. */
    fun aiProvider(): AiProvider? = dev.prostacked.settings.ProStackedToolSettings.get().state.provider ?: AiProvider.COPILOT.takeIf { demo }

    /** Returns the provider, or explains how to turn AI on when it is off. */
    fun requireAi(): AiProvider? = aiProvider() ?: null.also {
        notify("AI features are off", "$AI_OFF Nothing was sent to an AI provider.", NotificationType.INFORMATION, "Turn On AI") {
            com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(project, dev.prostacked.settings.AiProviderConfigurable::class.java)
        }
    }

    /** Once per installation, after the first successful refresh, tell people AI is off and how to turn it on. */
    private fun offerAi() {
        val properties = com.intellij.ide.util.PropertiesComponent.getInstance()
        if (demo || aiProvider() != null || properties.getBoolean(AI_OFFERED)) return
        properties.setValue(AI_OFFERED, true)
        NotificationGroupManager.getInstance().getNotificationGroup("ProStacked").createNotification("ProStacked AI is off",
            "ProStacked can review PRs, analyze feedback, fix review comments and draft PR descriptions with " +
                "Copilot, Codex, Claude Code or Gemini CLI. Choose a provider to turn AI on. Nothing is sent until you do.",
            NotificationType.INFORMATION).apply {
            addAction(NotificationAction.createSimpleExpiring("Choose AI Provider…") {
                if (!project.isDisposed) com.intellij.openapi.options.ShowSettingsUtil.getInstance()
                    .showSettingsDialog(project, dev.prostacked.settings.AiProviderConfigurable::class.java)
            })
            addAction(NotificationAction.createSimpleExpiring("Not Now") {})
        }.notify(project)
    }

    private fun notifyAiError(provider: AiProvider, detail: String) {
        val feedback = aiFailureFeedback(provider, detail)
        val notification = NotificationGroupManager.getInstance().getNotificationGroup("ProStacked")
            .createNotification(feedback.title, StringUtil.escapeXmlEntities(feedback.detail.substringBefore("\n\nDiagnostics:").take(1000)).replace("\n", "<br>"), NotificationType.ERROR)
        notification.addAction(NotificationAction.createSimple("View details") {
            if (!project.isDisposed) AiErrorDetails(project, feedback.title, feedback.detail).show()
        })
        notification.addAction(NotificationAction.createSimple("AI Settings") {
            com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(project, dev.prostacked.settings.AiProviderConfigurable::class.java)
        })
        if (feedback.install) notification.addAction(NotificationAction.createSimpleExpiring("Install ${provider.label}") {
            com.intellij.ide.BrowserUtil.browse(provider.installUrl)
        })
        notification.notify(project)
    }
    private fun notify(title: String, detail: String, type: NotificationType, actionTitle: String? = null, action: (() -> Unit)? = null) {
        if (project.isDisposed) return
        val notification = NotificationGroupManager.getInstance().getNotificationGroup("ProStacked")
            .createNotification(title, StringUtil.escapeXmlEntities(detail.take(2000)).replace("\n", "<br>"), type)
        if (actionTitle != null && action != null) notification.addAction(NotificationAction.createSimpleExpiring(actionTitle) {
            if (!project.isDisposed) action()
        })
        notification.notify(project)
    }
    fun <T> task(label: String, work: (Cancellation) -> T, done: (T) -> Unit = {}) = runTask(label, OperationKind.GENERAL, work, done = done)
    fun <T> task(label: String, work: (Cancellation) -> T, failed: (Throwable) -> Unit, done: (T) -> Unit) =
        runTask(label, OperationKind.GENERAL, work, failed = failed, done = done)
    /** Exclusive task that runs the configured AI provider. */
    fun <T> aiTask(label: String, work: (Cancellation) -> T, done: (T) -> Unit = {}) = runTask(label, OperationKind.AI, work, done = done)

    private val reads = java.util.concurrent.CopyOnWriteArrayList<Cancellation>()
    /**
     * View-only work: it must not change Git, GitHub or shared review state outside [done].
     * It runs beside an exclusive operation instead of waiting for it.
     */
    fun <T> read(label: String, work: (Cancellation) -> T, done: (T) -> Unit) {
        if (!state.busy) { task(label, work, done); return }
        val token = Cancellation().also(reads::add)
        scope.launch {
            val result = runCatching { withBackgroundProgress(project, label, cancellable = true) { cancellableBy(token) { work(token) } } }
            edt {
                reads.remove(token)
                result.fold(onSuccess = { value -> runCatching { done(value) }.onFailure { message(it.message ?: "Could not update the view.") } },
                    onFailure = { error ->
                        if (error !is java.util.concurrent.CancellationException && error !is ProcessCanceledException)
                            notify("$label failed", error.message ?: "The operation could not be completed.", NotificationType.ERROR)
                    })
            }
        }
    }

    fun reportMergeCleanup(lines: List<String>) {
        lines.forEach { stackTerminal?.append(it) }
        edt {
            notify("Local branch cleanup", lines.joinToString("\n"),
                if (lines.any { it.startsWith("Kept") || it.startsWith("Skipped") }) NotificationType.WARNING else NotificationType.INFORMATION)
        }
    }

    fun reportStackFeedback(feedback: StackOperationFeedback) {
        change { it.copy(stackFeedback = feedback) }
        notify(if (demo) "Demo: ${feedback.title}" else feedback.title,
            if (demo) "${feedback.detail}\nNo Git or GitHub changes were made." else feedback.detail,
            when (feedback.kind) {
                StackFeedbackKind.INFORMATION -> NotificationType.INFORMATION
                StackFeedbackKind.WARNING -> NotificationType.WARNING
                StackFeedbackKind.ERROR -> NotificationType.ERROR
            }, "View details") { showText(project, feedback.title, listOf(feedback.detail, feedback.output).filter(String::isNotBlank).joinToString("\n\n")) }
    }
    fun stackActionUnavailable(detail: String) = reportStackFeedback(StackOperationFeedback(
        "Stack action unavailable", detail, StackFeedbackKind.WARNING,
        repository = state.repository?.slug.orEmpty(), stack = state.stack))
    fun <T> stackTask(label: String, work: (Cancellation) -> T, stack: PrStack? = state.stack, needsStackCli: Boolean = true, done: (T) -> Unit = {}) {
        if (state.busy || !checkoutAvailable()) return
        val repo = state.repository
        var paused = false
        val terminal = repo?.let { StackOperationTerminal.open(project, it.root, label) }
        stackTerminal = terminal
        change { it.copy(stackFeedback = null) }
        runTask(label, OperationKind.GENERAL, { token ->
            try {
                if (!demo && repo != null && label != "Restoring stack modification") check(!StackModification(repo, runner).interrupted()) {
                    "Restore the interrupted modification from More stack actions before running another stack operation."
                }
                if (!demo && needsStackCli && repo != null) check(stackGateway(repo).available()) {
                    "Stack authoring needs the gh-stack extension. Run gh extension install github/gh-stack, then retry this action."
                }
                runner.withStackLog({ terminal?.append(it) }) { work(token) }
            } finally {
                paused = !demo && repo != null && stack != null && runCatching { stackRebaseInProgress(git(repo), stack) }.getOrDefault(false)
            }
        }, notifyOutcome = false, failed = { error ->
            val feedback = stackFailureFeedback(label, error, paused).copy(repository = repo?.slug.orEmpty(), stack = stack)
            terminal?.finish(feedback)
            stackTerminal = null
            if (!paused) clearPausedRebase(stack)
            reportStackFeedback(feedback)
            if (state.repository == repo) state.stack?.let(::refreshStackDetails)
        }) { value ->
            val feedback = if (value is StackSubmissionResult) stackSubmissionFeedback(value, paused)
                else if (value is StackRemovalResult) stackRemovalFeedback(value)
                else if (value is StackAddResult) stackAddFeedback(value)
                else stackSuccessFeedback(label, (value as? String).orEmpty(), paused)
            terminal?.finish(feedback)
            stackTerminal = null
            if (!paused) clearPausedRebase(stack)
            reportStackFeedback(feedback.copy(repository = repo?.slug.orEmpty(), stack = stack))
            done(value)
        }
    }
    /** The refreshed details take a while to load; don't offer to resolve a finished rebase until then. */
    private fun clearPausedRebase(stack: PrStack?) = change { it.withoutPausedRebase(stack) }
    private fun <T> runTask(label: String, kind: OperationKind, work: (Cancellation) -> T, openingPr: PullRequest? = null, failed: (Throwable) -> Unit = {}, attachingContext: Boolean = false, notifyOutcome: Boolean = true,
                            aiProvider: AiProvider? = aiProvider(),
                            committingSuggestion: SuggestionKey? = null,
                            done: (T) -> Unit = {}) {
        if (state.busy) { message("Wait for the current operation, or cancel it first."); return }
        cancelBackgroundRefresh()
        cancellation = Cancellation(); val token = cancellation
        val repository = state.repository?.slug.orEmpty()
        val pullNumber = state.snapshot?.pr?.number
        val aiOperation = kind.ai
        change { it.copy(busy = true, committingSuggestion = committingSuggestion, activeAiProvider = aiProvider.takeIf { aiOperation }, operationLabel = label, operationKind = kind, aiReviewRunning = kind == OperationKind.AI_REVIEW, attachingContext = attachingContext, openingPr = openingPr, snapshot = if (openingPr != null) null else it.snapshot, reviewDetails = if (openingPr != null) true else it.reviewDetails, message = label) }
        scope.launch {
            // Cancelling the IDE progress indicator and the ProStacked Cancel action both stop the token.
            val result = runCatching {
                withBackgroundProgress(project, label, cancellable = true) { cancellableBy(token) { work(token) } }
            }
            val actualBranch = if (demo) null else state.repository?.let { runCatching { git(it).branch() }.getOrNull() }
            edt {
                change { it.copy(busy = false, committingSuggestion = null, activeAiProvider = null, operationLabel = null, operationKind = null, aiReviewRunning = false, attachingContext = false, analyzingThread = null, generatingReplyThread = null, fixingThread = null, message = result.exceptionOrNull()?.message ?: "$label — complete") }
                if (actualBranch != null && actualBranch != state.branch) change { it.copy(branch = actualBranch, assessments = emptyMap()) }
                result.fold(onSuccess = { value ->
                    operationCompletionTitle(label)?.takeIf { notifyOutcome }?.let { title ->
                        val detail = when (label) {
                            "Publishing comment", "Publishing review" -> "$repository${pullNumber?.let { " #$it" }.orEmpty()} · Published to GitHub."
                            "Fixing feedback with AI" -> "$repository · Changes are local and uncommitted. Inspect and test them before committing."
                            else -> repository
                        }
                        notify(if (demo) "Demo: $title" else title, detail, NotificationType.INFORMATION)
                    }
                    runCatching { done(value) }.onFailure {
                        message(it.message ?: "Could not update the view.")
                        if (aiOperation && aiProvider != null) notifyAiError(aiProvider, it.message ?: "Could not open the AI result.")
                        else notify("Operation completed; view update failed", it.message ?: "Refresh ProStacked to update the view.", NotificationType.WARNING)
                    }
                }, onFailure = { error ->
                    failed(error)
                    val cancelled = error is java.util.concurrent.CancellationException || error is ProcessCanceledException
                    if (notifyOutcome && aiOperation && aiProvider != null && !cancelled) notifyAiError(aiProvider, error.message ?: "The AI operation failed.")
                    else if (notifyOutcome) notify(if (cancelled) "$label cancelled" else "$label failed",
                        error.message ?: if (cancelled) "Inspect any partial changes before retrying." else "The operation could not be completed.",
                        if (cancelled) NotificationType.INFORMATION else NotificationType.ERROR)
                })
                LocalFileSystem.getInstance().refresh(true)
            }
        }
    }
    val checkoutInUse get() = state.pausedConflict != null || stackTerminal != null || state.activeFixThreads.isNotEmpty() ||
        state.activeAiProvider != null || state.operationKind == OperationKind.CHECKOUT

    fun checkoutAvailable(): Boolean {
        if (tabs?.checkoutInUseByOther(this) != true) return true
        notify("Working tree in use", "Finish the AI or Git operation in the other ProStacked tab before changing this checkout.", NotificationType.WARNING)
        return false
    }

    fun cancel() { cancellation.cancel(); reads.forEach(Cancellation::cancel); message("Cancelling… any partial code changes remain available for inspection.") }
    fun connect(root: Path, afterConnected: () -> Unit = {}) {
        if (demo) { change { DemoData.state(root) }; return }
        task("Loading GitHub pull requests", { _ ->
            val cached = cache.read(root)
            try {
                val api = GitHubGateway(root, runner); val repo = api.repository(); val account = api.account()
                val pulls = api.pulls(repo)
                val stacks = cached?.takeIf { it.account == account && it.owner == repo.owner && it.name == repo.name }?.stacks.orEmpty()
                cache.write(repo, account, pulls, stacks)
                WorkspaceState(repo, account, pulls, stacks, branch = runCatching { GitWorkspace(root, runner).branch() }.getOrDefault("Detached HEAD"), message = "Ready for manual review. Open a PR to read its published changes.")
            } catch (e: Exception) {
                if (cached == null) {
                    if (e is java.util.concurrent.CancellationException) throw e
                    val issue = diagnoseSetup(root, runner) ?: throw e
                    return@task WorkspaceState(setup = issue, message = "${issue.title}. ${issue.detail}")
                }
                WorkspaceState(Repository(root, cached.owner, cached.name, cached.remote), cached.account, cached.pulls, cached.stacks,
                    branch = runCatching { GitWorkspace(root, runner).branch() }.getOrDefault("Detached HEAD"), offline = true,
                    message = "Offline cache · ${e.message}. Private drafts remain available; reconnect before publishing.")
            }
        }) { loaded ->
            if (loaded.setup != null) { change { loaded }; return@task }
            change { loaded.copy(activeFixThreads = it.activeFixThreads, activeFixProviders = it.activeFixProviders, waitingFixThreads = it.waitingFixThreads, feedbackFixStatus = it.feedbackFixStatus) }; startWatcher(); refreshWorktrees()
            if (!loaded.offline) loadStackMembership(loaded)
            afterConnected()
        }
    }

    fun openLinkedPull(root: Path, link: PullRequestLink, opened: () -> Unit) {
        if (state.busy) return
        if (state.repository?.root != root || !state.repository?.slug.equals(link.slug, true)) {
            connect(root) {
                if (state.repository?.slug.equals(link.slug, true)) openLinkedPull(root, link, opened)
                else notify("Repository does not match", "Open the project for ${link.slug} and retry.", NotificationType.ERROR)
            }
            return
        }
        val repo = state.repository ?: return
        task("Finding PR #${link.number}", {
            check(repo.slug.equals(link.slug, true)) { "The open repository does not match ${link.slug}." }
            github().pull(repo, link.number)
        }, failed = { error ->
            notify("Could not open PR #${link.number}", "${error.message ?: "Check GitHub access."} Use Open PR from URL to retry.", NotificationType.ERROR, "Retry") {
                openLinkedPull(root, link, opened)
            }
        }) { pr ->
            opened()
            openReview(pr)
        }
    }
    private fun loadStackMembership(loaded: WorkspaceState) {
        val repo = loaded.repository ?: return
        scope.launch {
            val stacks = runCatching { cache.mergeStacks(stackGateway(repo).remote(), loaded.stacks) }.getOrNull() ?: return@launch
            edt {
                if (state.repository == repo && state.account == loaded.account && state.stacks == loaded.stacks && !state.busy) {
                    cache.write(repo, state.account, state.pulls, stacks)
                    change { it.copy(stacks = stacks) }
                }
            }
        }
    }
    fun rememberStack(stack: PrStack, branch: String) {
        val repo = state.repository ?: return
        val stacks = state.stacks.filterNot { sameStack(it, stack) } + stack
        cache.write(repo, state.account, state.pulls, stacks)
        change { it.copy(stacks = stacks, stack = stack.takeIf { state.stack != null }, branch = branch) }
    }
    private fun startWatcher() {
        if (initialized) return; initialized = true
        scope.launch {
            while (isActive) {
                delay(3000)
                val current = state; val repo = current.repository ?: continue
                if (current.busy || demo) continue
                val branch = runCatching { git(repo).branch() }.getOrDefault("Detached HEAD")
                if (branch != current.branch) change {
                    it.copy(branch = branch, message = "Checked out: $branch")
                }
            }
        }
    }
    fun cancelBackgroundRefresh() { backgroundRefresh?.cancel(); backgroundRefresh = null }

    private var rateLimitNotice: java.time.Instant? = null
    /** True while GitHub's rate limit is low; automatic refresh waits for the reset so manual actions keep a reserve. */
    fun rateLimitPaused(): Boolean {
        val owner = home ?: this
        val low = GitHubRateLimits.low() ?: return false
        if (owner.rateLimitNotice != low.reset) {
            owner.rateLimitNotice = low.reset
            val time = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(low.reset)
            notify("GitHub rate limit is low",
                "${low.remaining} of ${low.limit} ${low.resource} requests left until $time. Automatic refresh is paused until then; manual refresh still works.",
                NotificationType.WARNING)
        }
        return true
    }

    private val announced = mutableSetOf<String>()
    /** Balloons for review requests, review outcomes and failed checks; muted from Settings › Notifications. */
    private fun announceActivity(before: List<PullRequest>, after: List<PullRequest>) {
        val owner = home ?: this
        if (demo || project.isDisposed) return
        val repo = state.repository ?: return
        pullActivity(state.account, before, after)
            .filter { owner.announced.add("${repo.slug}:${it.pr.number}:${it.kind}:${it.pr.headSha}") }
            .forEach { activity ->
                val pr = activity.pr
                val detail = when (activity.kind) {
                    PullActivityKind.REVIEW_REQUESTED -> "${pr.author} requested your review"
                    PullActivityKind.APPROVED -> "A reviewer approved your pull request"
                    PullActivityKind.CHANGES_REQUESTED -> "A reviewer requested changes"
                    PullActivityKind.CHECKS_FAILED -> "A check failed on ${pr.head}"
                }
                NotificationGroupManager.getInstance().getNotificationGroup("ProStacked Activity")
                    .createNotification(activity.kind.title,
                        "<b>#${pr.number}</b> ${StringUtil.escapeXmlEntities(pr.title.take(200))}<br>${StringUtil.escapeXmlEntities(detail)}",
                        if (activity.kind == PullActivityKind.CHECKS_FAILED) NotificationType.WARNING else NotificationType.INFORMATION)
                    .addAction(NotificationAction.createSimpleExpiring("Open") {
                        if (!project.isDisposed) {
                            com.intellij.openapi.wm.ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)?.show()
                            owner.openReview(pr)
                        }
                    })
                    .notify(project)
            }
    }

    private data class BackgroundUpdate(
        val pulls: List<PullRequest>, val stacks: List<PrStack>, val review: ReviewSnapshot?, val details: StackDetails?,
    )

    /** Read visible details independently so a failed request leaves the last good data in place. */
    fun refreshInBackground(all: Boolean, reviewVisible: Boolean, stackVisible: Boolean,
                            checksOnly: Boolean = false, stillVisible: () -> Boolean) {
        val before = state; val repo = before.repository ?: return
        if (demo || before.busy || before.offline || backgroundRefresh != null || !stillVisible()) return
        if (rateLimitPaused()) return
        val token = Cancellation(); backgroundRefresh = token
        scope.launch {
            val result = runCatching {
                val readRunner = object : ProcessRunner() {
                    override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                                     timeout: java.time.Duration, onLine: (String) -> Unit): CommandResult =
                        runner.run(root, arguments, input, token, timeout, onLine)
                }
                val api = GitHubGateway(repo.root, readRunner)
                if (checksOnly) {
                    val old = requireNotNull(before.snapshot)
                    val latest = api.pull(repo, old.pr.number)
                    val review = if (old.matchesRevision(latest)) {
                        old.copy(pr = latest.copy(baseSha = old.pr.baseSha), checks = api.checks(repo, latest))
                    } else ReviewLoader(repo, runner, token).load(old.pr.number, latest)
                    return@runCatching BackgroundUpdate(before.pulls.withReadiness(latest), before.stacks, review, null)
                }
                val pulls = runCatching { api.pulls(repo, if (all) "all" else "open") }.getOrDefault(before.pulls)
                token.check()
                val review = before.snapshot?.takeIf { reviewVisible }?.let { old ->
                    runCatching { ReviewLoader(repo, runner, token).load(old.pr.number) }.getOrNull()
                }
                token.check()
                val stacks = runCatching { cache.mergeStacks(StackGateway(repo, readRunner, api).remote(), before.stacks) }
                    .getOrDefault(before.stacks)
                token.check()
                val details = before.stack?.takeIf { stackVisible }?.let { old ->
                    val stack = stacks.firstOrNull { sameStack(it, old) } ?: old
                    runCatching { StackDetailsLoader(repo, readRunner, token).load(stack) }
                        .getOrNull()
                }
                token.check()
                BackgroundUpdate(pulls, stacks, review, details)
            }
            edt {
                if (backgroundRefresh === token) {
                    backgroundRefresh = null
                    if (stillVisible()) result.onSuccess { update ->
                        val next = refreshedWorkspaceLists(before, state, update.pulls, update.stacks, update.review, update.details)
                        announceActivity(before.pulls, next.pulls)
                        if (next != state) {
                            val pr = next.snapshot?.pr
                            if (pr != null && pr.headSha != before.snapshot?.pr?.headSha)
                                store.invalidate(before.account, repo.slug, pr.number, pr.headSha)
                            change { next }
                        }
                    }
                }
                // A transient read failure keeps the current lists; the next visible tick retries.
            }
        }
    }

    fun refresh(all: Boolean = false, includeStacks: Boolean = true) {
        val repo = state.repository ?: return
        if (demo) { message("Demo data · no GitHub requests or branch changes"); return }
        if (state.offline) { (home ?: this).connect(repo.root); return }
        var stackReadError: String? = null
        task(if (includeStacks) "Refreshing pull requests and stacks" else "Refreshing pull requests", { _ ->
            val api = github(repo)
            val pulls = api.pulls(repo, if (all) "all" else "open")
            val stacks = if (includeStacks) cache.mergeStacks(runCatching { stackGateway(repo).remote() }
                .onFailure { stackReadError = it.message ?: "GitHub stack data is unavailable." }.getOrDefault(state.stacks), state.stacks) else state.stacks
            cache.write(repo, state.account, pulls, stacks)
            val old = state.snapshot
            val snapshot = if (old != null) load(repo, old.pr.number) else null
            Triple(pulls, stacks, snapshot)
        }) { (prs, stacks, snapshot) ->
            announceActivity(state.pulls, prs)
            offerAi()
            refreshWorktrees()
            val selected = state.stack?.let { previous -> stacks.firstOrNull { sameStack(it, previous) } }
            change { current ->
                val path = current.snapshot?.let {
                    DiffFileNavigation(it.files, current.selectedDiffPath).selectionAfterRefresh(snapshot?.files.orEmpty(), current.selectedDiffPath)
                }
                current.copy(pulls = prs, stacks = stacks, snapshot = snapshot, stack = selected, selectedDiffPath = path,
                    assessments = if (current.snapshot?.pr?.headSha == snapshot?.pr?.headSha) current.assessments else emptyMap(),
                    revision = current.revision + 1)
            }
            rateLimitPaused()
            stackReadError?.let { notify("Stack refresh incomplete", "Pull requests were refreshed, but the previous stack list was retained.\n$it", NotificationType.WARNING) }
            selected?.let(::refreshStackDetails)
        }
    }
    fun refreshReview(key: ReviewTabKey) {
        val previous = state.snapshotFor(key) ?: return
        val repo = state.repository ?: return
        if (state.busy || state.offline) return
        if (demo) { change { it.copy(revision = it.revision + 1, message = "Demo PR refreshed") }; return }
        task("Refreshing PR #${previous.pr.number}", { _ -> load(repo, previous.pr.number) }) { fresh ->
            if (state.snapshotFor(key) == null) return@task
            change { current ->
                val selection = DiffFileNavigation(previous.files, current.selectedDiffPath)
                    .selectionAfterRefresh(fresh.files, current.selectedDiffPath)
                current.copy(snapshot = fresh, selectedDiffPath = selection, revision = current.revision + 1,
                    assessments = if (fresh.pr.headSha == previous.pr.headSha) current.assessments else emptyMap())
            }
        }
    }
    private fun cachedSnapshot(repo: Repository, account: String, number: Int): Path {
        val session = ReviewSession(repo.root.toString(), repo.slug, account, number)
        return dataDir.resolve("cache/${session.storageKey}.json")
    }
    private fun cacheSnapshot(repo: Repository, account: String, snapshot: ReviewSnapshot) {
        cacheReview(cachedSnapshot(repo, account, snapshot.pr.number), snapshot) { error ->
            com.intellij.openapi.diagnostic.Logger.getInstance(WorkspaceService::class.java)
                .warn("Could not update the offline review cache", error)
        }
    }
    private fun load(repo: Repository, number: Int, checkoutPr: PullRequest? = null,
                     token: Cancellation = Cancellation(), progress: (String) -> Unit = {}): ReviewSnapshot {
        val snapshot = ReviewLoader(repo, runner, token).load(number, checkoutPr, progress)
        store.invalidate(state.account, repo.slug, number, snapshot.pr.headSha)
        cacheSnapshot(repo, state.account, snapshot)
        return snapshot
    }
    fun findBaseBranchPullRequest(pr: PullRequest, done: (Result<PullRequest?>) -> Unit): Job {
        val current = state
        val repo = requireNotNull(current.repository)
        return scope.launch {
            val result = runCatching {
                if (demo || current.offline) baseBranchPullRequest(repo.slug, pr.base, pr.number, current.pulls)
                else github(repo).pullForBranch(repo, pr.base, pr.number)
            }
            if (isActive) edt { done(result) }
        }
    }
    fun loadPullRequestCommits(pr: PullRequest, done: (Result<List<CreationCommit>>) -> Unit): Job {
        val repo = requireNotNull(state.repository)
        return scope.launch {
            val result = runCatching {
                if (demo) listOf(CreationCommit(pr.headSha, pr.title, pr.author, pr.createdAt.orEmpty()))
                else PullRequestCommits(github(repo), repo).list(pr)
            }
            if (isActive) edt { done(result) }
        }
    }
    fun loadReviewers(repo: Repository, pr: PullRequest, done: (Result<ReviewerDirectory>) -> Unit): Job {
        val key = reviewerKey(repo, pr)
        return scope.launch {
        val result = runCatching {
            if (demo) ReviewerDirectory(listOf(ReviewerOption("alex", "Alex"), ReviewerOption("sam", "Sam"),
                ReviewerOption("engineering", "Engineering", team = true)).filterNot { !it.team && it.login == pr.author })
            else github(repo).reviewers(repo, pr)
        }
        if (isActive) {
            result.getOrNull()?.takeIf { it.warnings.isEmpty() }?.let { reviewerLists.put(key, it) }
            edt { done(result) }
        }
        }
    }
    private val origins = mutableMapOf<ReviewSession, PrStack?>()
    fun openReview(pr: PullRequest) {
        tabs?.let { it.openReview(pr); return }
        loadReview(pr, null)
    }
    fun loadReview(pr: PullRequest, origin: PrStack?) = openPublished(pr, origin, null)
    fun openEditorReview(pr: PullRequest, kind: ReviewTabKind) = openPublished(pr, origins[session(pr)], kind)
    fun reviewLayer(stack: PrStack, layer: StackLayer) {
        val number = layer.pr ?: return
        val pr = state.pulls.firstOrNull { it.number == number }
        if (pr != null) tabs?.openReview(pr, stack) ?: openPublished(pr, stack, null)
        else if (state.offline) message("Reconnect to load PR #$number.")
        else task("Finding PR #$number", { github().pull(requireNotNull(state.repository), number) }) { tabs?.openReview(it, stack) ?: openPublished(it, stack, null) }
    }
    private fun openPublished(pr: PullRequest, origin: PrStack?, editor: ReviewTabKind?, draftsFirst: Boolean = false) {
        val repo = state.repository ?: return
        val key = session(pr)
        if (state.busy) return
        refreshWorktrees()
        origins[key] = origin
        change { it.copy(stackOrigin = origin) }
        runTask("Opening PR #${pr.number}…", OperationKind.GENERAL, { token ->
            if (demo) {
                repeat(4) { token.check(); Thread.sleep(100) }
                token.check()
                return@runTask DemoData.snapshot(pr).let { it.copy(files = it.files.map { file -> file.copy(viewed = demoViewedFiles[pr.number]?.contains(file.path) == true) }) }
            }
            token.check()
            if (state.offline) {
                message("Opening cached review…")
                val path = cachedSnapshot(repo, key.account, pr.number)
                val legacy = dataDir.resolve("cache/${key(repo.root)}-${pr.number}.json")
                val source = if (Files.isRegularFile(path)) path else legacy
                check(Files.isRegularFile(source)) { "This PR has not been cached. Reconnect to load its review." }
                val saved = json.fromJson(Files.readString(source), ReviewSnapshot::class.java)
                val cached = if (source == path) saved else {
                    check(saved.pr.number == pr.number && saved.pr.url == pr.url && saved.pr.headSha == pr.headSha &&
                        saved.pr.headRepository == pr.headRepository) { "Reconnect to refresh this older cache for the current PR." }
                    saved.copy(files = saved.files.map { it.copy(viewed = null) })
                }
                token.check()
                return@runTask cached
            }
            message("Fetching PR #${pr.number}…")
            load(repo, pr.number, token = token, progress = ::message)
        }, openingPr = pr) { snapshot ->
            // Back cancels navigation even if a request completes before cancellation reaches the CLI.
            if (state.openingPr?.number != pr.number || state.repository != repo) return@runTask
            if (state.account != key.account) return@runTask
            val lastFile = progress.get(key).file
            val file = snapshot.files.firstOrNull { it.path == lastFile }
            change { it.copy(snapshot = snapshot, openingPr = null, stackOrigin = origin, showDrafts = draftsFirst,
                assessments = emptyMap(), feedbackFixStatus = emptyMap(), reviewCommentTarget = null, discussionDraft = null,
                reviewDetails = true, selectedDiffPath = file?.path) }
            if (draftsFirst) showDrafts()
            else if (tabs == null || tabs?.active() == this) {
                if (file != null && editor != ReviewTabKind.SUMMARY) openDiff(file, focus = true) else openSummary()
            }
        }
    }
    fun openStack(stack: PrStack, selectedBranch: String? = null) {
        tabs?.let { it.openStack(stack, selectedBranch, this); return }
        loadStack(stack, selectedBranch)
    }
    fun loadStack(stack: PrStack, selectedBranch: String?) {
        change { it.copy(stack = stack, stackSelection = selectedBranch, stackDetails = null, stackDetailsError = null) }
        refreshStackDetails(stack)
    }
    fun refreshStackDetails(stack: PrStack) {
        val repo = state.repository ?: return
        if (state.busy || state.stack?.let { sameStack(it, stack) } != true) return
        if (demo) {
            val details = StackDetails(stack, stack.layers.mapIndexed { index, layer ->
                DemoData.layerDetails(layer, index, state.pulls.firstOrNull { it.number == layer.pr })
            }, state.branch, tracking = StackTracking.TRACKED, rebaseInProgress = stack == DemoData.pausedStack && demoRecoveryPaused,
                pausedBranch = "demo/rebase-recovery".takeIf { stack == DemoData.pausedStack && demoRecoveryPaused })
            change { it.copy(stackDetails = details, stackDetailsError = null) }; return
        }
        change { it.copy(stackDetailsError = null) }
        runTask("Loading stack details", OperationKind.GENERAL, { token -> StackDetailsLoader(repo, runner, token).load(stack) },
            failed = { error -> if (state.stack?.let { sameStack(it, stack) } == true) change { it.copy(stackDetailsError = error.message) } }) { details ->
            if (state.repository == repo && state.stack?.let { sameStack(it, stack) } == true)
                change { it.copy(stack = stack, branch = details.branch, stackDetails = details, stackDetailsError = null) }
        }
    }
    fun forgetStack(stack: PrStack) {
        val repo = state.repository ?: return
        val remaining = state.stacks.filterNot { sameStack(it, stack) }
        cache.write(repo, state.account, state.pulls, remaining)
        change { it.copy(stacks = remaining, stack = null, stackDetails = null, stackDetailsError = null) }
        tabs?.close(this)
    }
    fun openConflictTools(component: javax.swing.JComponent) {
        val manager = com.intellij.openapi.actionSystem.ActionManager.getInstance()
        val action = manager.getAction("Git.ResolveConflicts")
        if (action == null || demo) return openLocalChanges()
        // Git.ResolveConflicts reads the IDE change list, which can lag behind a CLI merge.
        com.intellij.openapi.vfs.VirtualFileManager.getInstance().asyncRefresh {
            if (disposed || project.isDisposed) return@asyncRefresh
            com.intellij.openapi.vcs.changes.VcsDirtyScopeManager.getInstance(project).markEverythingDirty()
            com.intellij.openapi.vcs.changes.ChangeListManager.getInstance(project).invokeAfterUpdate(true) {
                if (!disposed && !project.isDisposed && component.isShowing)
                    manager.tryToExecute(action, null, component, "ProStacked", true)
            }
        }
    }

    fun openLocalChanges() {
        val windows = com.intellij.openapi.wm.ToolWindowManager.getInstance(project)
        (windows.getToolWindow("Commit") ?: windows.getToolWindow("Version Control"))?.activate(null)
    }

    private fun showCheckoutBlocked(error: Throwable, retry: () -> Unit) {
        if (error is java.util.concurrent.CancellationException || error is ProcessCanceledException) return
        when (com.intellij.openapi.ui.Messages.showDialog(project, error.message.orEmpty(), "Checkout blocked",
            arrayOf("Open local changes", "Retry checkout", "Cancel"), 2, null)) {
            0 -> openLocalChanges()
            1 -> SwingUtilities.invokeLater(retry)
        }
    }

    fun refreshWorktrees() {
        val repo = state.repository ?: return
        if (demo) return
        scope.launch {
            val found = runCatching { git(repo).worktrees() }.getOrNull() ?: return@launch
            change { if (it.repository == repo) it.copy(worktrees = found) else it }
        }
    }

    fun openPrWorktree(path: Path) {
        if (!java.nio.file.Files.isDirectory(path)) { message("Worktree is unavailable: $path. Refresh the PR list."); return }
        val existing = com.intellij.ide.impl.ProjectUtil.findAndFocusExistingProjectForPath(path)
        if (existing == null) com.intellij.ide.impl.ProjectUtil.openOrImport(path, null, true)
    }

    fun withReviewCheckout(action: String, needsAi: Boolean = false,
                           provider: AiProvider? = aiProvider(), proceed: () -> Unit) {
        val snapshot = state.snapshot ?: return
        val repo = state.repository ?: return
        if (state.offline || state.busy || !checkoutAvailable()) return
        val account = state.account
        val pr = snapshot.pr
        fun current() = state.repository == repo && state.account == account &&
            state.snapshot?.pr == pr && !state.busy && !state.offline
        fun checkout() {
            if (!current() || !checkoutAvailable()) return
            if (!demo) saveWorkspaceDocuments()
            runTask("Checking out ${pr.head}", OperationKind.CHECKOUT, { token ->
                if (!demo) {
                    requireReviewIdentity(repo, snapshot, account)
                    git(repo).checkout(pr, repo, token)
                    git(repo).requirePublishedCheckout(pr)
                }
            }, notifyOutcome = false, failed = { error ->
                val retry = { withReviewCheckout(action, needsAi, provider, proceed) }
                if (current()) {
                    if (error is RewrittenBranchException) SwingUtilities.invokeLater { WorkspaceActions(this).updateRewrittenBranch(pr, error, retry) }
                    else showCheckoutBlocked(error, retry)
                }
            }) {
                if (current()) { change { it.copy(branch = pr.head) }; proceed() }
            }
        }
        task("Checking checkout for PR #${pr.number}", { _ ->
            if (demo) Triple(state.branch, state.branch == pr.head, emptyList<PrWorktree>()) else {
                val git = git(repo)
                val branch = runCatching { git.branch() }.getOrDefault("Detached HEAD")
                Triple(branch, branch == pr.head && git.head() == pr.headSha, git.worktrees())
            }
        }) { (branch, matches, worktrees) ->
            change { it.copy(worktrees = worktrees) }
            if (!current() || !checkoutAvailable()) return@task
            if (needsAi && !demo) {
                if (provider == null) { requireAi(); return@task }
                if (runCatching { runner.executable(provider.executable) }.isFailure) {
                    notifyAiError(provider, "Install ${provider.label} CLI or configure its executable in ProStacked Settings, then retry $action.")
                    return@task
                }
            }
            if (matches) proceed()
            else {
                val other = prWorktree(worktrees, pr, repo.slug)?.takeIf { !sameWorktreePath(it.path, repo.root) }
                if (other != null) {
                    if (confirm(project, action, "${pr.head} is checked out in:\n${other.path}\n\nOpen that worktree, then run $action there?", "Open PR worktree")) openPrWorktree(other.path)
                } else {
                    if (demo) {
                        if (confirm(project, action, "Check out ${pr.head} to continue?", "Check out ${pr.head}")) checkout()
                        return@task
                    }
                    val target = repo.root.resolveSibling("${repo.root.fileName}-pr-${pr.number}")
                    when (com.intellij.openapi.ui.Messages.showDialog(project,
                        "Current checkout: $branch\nRequired: ${pr.head} at ${pr.headSha.take(10)}\n\nYou can check out here or create a separate worktree at:\n$target",
                        action, arrayOf("Check out here", "Create PR worktree", "Cancel"), 2, null)) {
                        0 -> checkout()
                        1 -> task("Creating PR worktree", { token -> git(repo).createPrWorktree(pr, repo, target, token) }) {
                            refreshWorktrees(); openPrWorktree(it)
                        }
                    }
                }
            }
        }
    }

    fun canCheckoutPullRequest() = !disposed && state.repository != null && !state.busy && !state.offline && !hasPausedStackRebase(state)

    /** Checks out a PR's branch from the inbox, without opening its review first. */
    fun checkoutPullRequest(pr: PullRequest) {
        val repo = state.repository ?: return
        val account = state.account
        fun current() = canCheckoutPullRequest() && state.repository == repo && state.account == account && checkoutAvailable()
        fun checkout() {
            if (!current()) return
            if (!demo) saveWorkspaceDocuments()
            val stacks = state.stacks
            runTask("Checking out ${pr.head}", OperationKind.CHECKOUT, { token ->
                if (demo) pr.head else {
                    check(!StackModification(repo, runner).interrupted()) {
                        "Restore the interrupted modification from More stack actions before checking out a branch."
                    }
                    val workspace = git(repo)
                    check(stacks.none { stackRebaseInProgress(workspace, it) }) { "Continue or abort the paused stack rebase before checking out a branch." }
                    workspace.checkoutPull(pr, repo, token)
                }
            }, notifyOutcome = false, failed = { error ->
                if (current()) showCheckoutBlocked(error, ::checkout)
            }) { branch ->
                if (state.repository == repo) change { it.copy(branch = branch, message = "Checked out $branch.") }
            }
        }
        if (!current()) return
        val other = if (demo) null else otherPrWorktree(state.worktrees, pr, repo.slug, repo.root)
        if (other != null) {
            if (confirm(project, "Check out branch", "${pr.head} is already checked out in:\n${other.path}", "Open PR worktree")) openPrWorktree(other.path)
        } else if (confirm(project, "Check out branch", "Check out ${pr.head} in the current working tree?", "Check out here")) checkout()
    }

    fun checkoutLayer(layer: StackLayer, trackStack: Boolean = false) {
        val repo = state.repository ?: return
        val stack = state.stack ?: return
        val account = state.account
        fun current() = !disposed && state.repository == repo && state.account == account &&
            state.stack == stack && !state.busy && !state.offline && checkoutAvailable() && !hasPausedStackRebase(state)

        fun checkout() {
            if (!current()) return
            if (!demo) saveWorkspaceDocuments()
            runTask("Checking out ${layer.branch}", OperationKind.CHECKOUT, { token ->
                if (demo) layer.branch else {
                    check(!StackModification(repo, runner).interrupted()) {
                        "Restore the interrupted modification from More stack actions before checking out a branch."
                    }
                    val workspace = git(repo)
                    if (runCatching { workspace.branch() }.getOrNull() != layer.branch) {
                        check(!stackRebaseInProgress(workspace, stack)) { "Continue or abort the paused stack rebase before checking out a branch." }
                        when {
                            trackStack -> stackGateway(repo).checkout(layer, token)
                            layer.branch in workspace.branches() -> workspace.checkoutBranch(layer.branch)
                            layer.pr != null -> workspace.checkout(github(repo).pull(repo, layer.pr), repo, token)
                            else -> stackGateway(repo).checkout(layer, token)
                        }
                    }
                    workspace.branch()
                }
            }, notifyOutcome = false, failed = { error ->
                if (current()) showCheckoutBlocked(error, ::checkout)
            }) { branch ->
                if (current()) {
                    change { it.copy(branch = branch, message = "Checked out $branch.") }
                    refreshStackDetails(stack)
                }
            }
        }

        if (!current()) return
        val prompt = if (trackStack) "Check out ${layer.branch} and set up local tracking for stack #${stack.number}?"
            else "Check out ${layer.branch} in the current working tree?"
        if (confirm(project, "Check out branch", prompt, "Check out here")) checkout()
    }
    fun pullCreation(repo: Repository) = PullRequestCreation(repo, runner, github(repo))
    fun createPullRequest(repo: Repository, request: PullCreationRequest, complete: (PullRequest) -> Unit, layer: LayerPullRequest? = null, onExisting: (PullRequest) -> Unit = {}) {
        if (state.repository != repo || state.busy || state.offline) return
        task("Creating pull request", { token ->
            try {
                if (demo) {
                    request.validate()
                    existingOpenPullRequest(state.pulls, repo.slug, request.preview.head.name, request.preview.base.name)
                        ?.let { throw ExistingPullRequestException(it) }
                    val template = DemoData.state(repo.root).pulls.first()
                    PullCreationResult(template.copy(number = (state.pulls.maxOfOrNull { it.number } ?: 0) + 1,
                        title = request.title, body = request.body, head = request.preview.head.name, base = request.preview.base.name,
                        draft = request.draft, author = state.account), emptyList())
                } else pullCreation(repo).create(request, token).let { result ->
                    val warning = layer?.let { stackGateway(repo).linkLayer(it, result.pr.number, token) }
                    result.copy(warnings = result.warnings + listOfNotNull(warning))
                }
            } catch (existing: ExistingPullRequestException) {
                PullCreationResult(existing.pullRequest, emptyList(), created = false)
            }
        }) { result ->
            if (!result.created) {
                onExisting(result.pr)
                message("A pull request already exists: #${result.pr.number}. Open it or select different branches.")
                return@task
            }
            // Publish the returned PR immediately, even if GitHub's list endpoint still lags.
            change { it.withCreatedPull(result.pr) }
            if (!demo) (home ?: this).let { inbox -> inbox.loadStackMembership(inbox.state) }
            notify(if (demo) "Demo pull request created" else "Pull request #${result.pr.number} created",
                (listOf("${repo.slug} · ${result.pr.title}") + result.warnings).joinToString("\n"),
                if (result.warnings.isEmpty()) NotificationType.INFORMATION else NotificationType.WARNING)
            complete(result.pr)
        }
    }
    fun setFileViewed(tab: ReviewTabKey, path: String, viewed: Boolean) {
        val snapshot = state.snapshotFor(tab) ?: return
        val repo = state.repository ?: return
        val file = snapshot.files.firstOrNull { it.path == path } ?: return
        if (state.busy || state.offline || file.viewed == null) return
        fun apply(value: Boolean) = change { current ->
            val active = current.snapshotFor(tab)
            if (active?.pr?.headSha != snapshot.pr.headSha) current else current.copy(
                snapshot = active.copy(files = active.files.map { if (it.path == path) it.copy(viewed = value) else it }),
                revision = current.revision + 1)
        }
        if (demo) {
            val marked = demoViewedFiles.getOrPut(snapshot.pr.number) { mutableSetOf() }
            if (viewed) marked.add(path) else marked.remove(path)
            apply(viewed); return
        }
        apply(viewed)
        runTask(if (viewed) "Marking file viewed" else "Marking file unviewed", OperationKind.GENERAL, { _ ->
            git(repo).exclusive {
                val api = github(repo)
                requireReviewIdentity(repo, snapshot, tab.account)
                api.viewed(snapshot.pr, path, viewed)
                val updated = snapshot.copy(files = snapshot.files.map { if (it.path == path) it.copy(viewed = viewed) else it })
                cacheSnapshot(repo, tab.account, updated)
            }
        }, failed = { apply(file.viewed) })
    }
    fun openSummary() { change { it.copy(reviewDetails = true, showChecks = false) }; openTab(ReviewTabKind.SUMMARY) }
    fun openChecks() { change { it.copy(reviewDetails = true, showChecks = true) }; openTab(ReviewTabKind.SUMMARY) }
    fun clearSubmittedProgress(key: ReviewSession, submitted: Set<String>) = edt {
        progress.update(key) { it.copy(summary = "", event = "COMMENT", selection = it.selection - submitted, draftId = it.draftId?.takeUnless(submitted::contains)) }
    }
    fun navigateDraft(draft: ReviewDraft, edit: Boolean = false) {
        val snapshot = state.snapshot ?: return
        if (drafts().none { it.id == draft.id }) return
        progress.update(session()) { it.copy(draftId = draft.id) }
        if (draft.kind == DraftKind.REVIEW) {
            if (state.offline && draft.state in setOf(DraftState.PUBLISHING, DraftState.FAILED)) { showText(project, "Review summary", draft.body); return }
            if (state.offline) ComposeDialog(this, draft).show() else reviewActions.publish()
            return
        }
        if (needsReviewRecheck(draft, snapshot)) {
            if (draft.kind == DraftKind.INLINE) reanchor(this, draft)
            else showText(project, "Conversation unavailable", "This conversation changed. Copy your draft to a current conversation or discard it from Drafts.")
            return
        }
        val thread = snapshot.threads.firstOrNull { it.id == draft.threadId }
        val target = draftTarget(snapshot, draft)?.copy(edit = edit)
        val file = snapshot.files.firstOrNull { it.path == target?.path }
        if (file != null) openDiff(file, focus = true, target = target)
        else if (thread != null) ThreadDialog(this, thread).show()
        else {
            openSummary()
            change { it.copy(discussionDraft = draft.id) }
        }
    }
    fun openReviewThread(thread: ReviewThread) {
        val snapshot = state.snapshot ?: return
        val current = snapshot.threads.firstOrNull { it.id == thread.id } ?: return
        val file = snapshot.files.firstOrNull { it.path == current.path }
        if (file == null) { message("${current.path} is no longer in this PR's changed files."); return }
        openDiff(file, focus = true, target = reviewCommentTarget(snapshot, current))
    }
    fun switchComparison(preview: CreationDiffPreview?) {
        change { it.switchComparison(preview) }
        openTab(ReviewTabKind.DIFF, false)
    }

    fun selectDiffPath(path: String) {
        val history = state.inspection
        if (history == null) {
            progress.update(session()) { it.copy(file = path) }
            change { it.copy(selectedDiffPath = path, reviewCommentTarget = null) }
        } else if (history.preview.files.any { it.path == path }) {
            change { it.copy(inspection = history.copy(path = path)) }
        }
    }

    fun openDisplayedDiff(file: ChangedFile, focus: Boolean) {
        if (state.inspection == null) return openDiff(file, focus)
        selectDiffPath(file.path)
        openTab(ReviewTabKind.DIFF, focus)
    }

    fun openDiff(file: ChangedFile, focus: Boolean = false, target: ReviewCommentTarget? = null) {
        val snapshot = state.snapshot ?: return
        if (snapshot.files.none { it.path == file.path }) return
        progress.update(session()) { it.copy(file = file.path) }
        change { it.copy(inspection = null, selectedDiffPath = file.path, reviewDetails = true, reviewCommentTarget = target) }
        openTab(ReviewTabKind.DIFF, focus)
    }
    private fun openTab(kind: ReviewTabKind, focus: Boolean = true) = edt {
        val repo = state.repository ?: return@edt
        val pr = if (kind == ReviewTabKind.STACK) null else state.snapshot?.pr ?: return@edt
        val key = ReviewTabKey(repo.root.toString(), repo.slug, pr?.number, kind, state.account)
        lastEditor = kind
        val file = editorFiles.getOrPut(key) { ReviewVirtualFile(key, pr, this) }
        try {
            check(OpenFileDescriptor(project, file).navigateInEditor(project, focus)) {
                "No editor could open ${file.name}."
            }
        } catch (error: ProcessCanceledException) {
            throw error
        } catch (error: Exception) {
            notify("Could not open review tab", error.message ?: file.name, NotificationType.ERROR)
        }
    }
    fun loadDiff(snapshot: ReviewSnapshot, file: ChangedFile, done: (Result<Pair<String, String>>) -> Unit): Job {
        val repo = requireNotNull(state.repository)
        return scope.launch {
            val result = runCatching {
                if (demo) DemoData.contents(file)
                else {
                    diffContents(repo, snapshot, file)
                }
            }
            if (isActive) edt { done(result) }
        }
    }
    fun diffContents(repo: Repository, snapshot: ReviewSnapshot, file: ChangedFile,
                     preview: CreationDiffPreview? = null): Pair<String, String> {
        val comparison = preview ?: CreationDiffPreview(snapshot.pr.baseSha, snapshot.pr.headSha, snapshot.files)
        val name = key(Path.of("${repo.slug}/${comparison.beforeSha}/${comparison.afterSha}/${file.path}"))
        val path = dataDir.resolve("contents/$name.json")
        if (Files.exists(path)) {
            val content = com.google.gson.JsonParser.parseString(Files.readString(path)).obj()
            return content.str("before") to content.str("after")
        }
        check(!state.offline) { "This file was not cached. Reconnect to load its published diff." }
        val (before, after) = PullRequestCommits(github(repo), repo).content(comparison, file)
        Files.createDirectories(path.parent)
        Files.writeString(path, json.toJson(objectOf("before" to before, "after" to after)))
        return before to after
    }
    fun drafts(): List<ReviewDraft> {
        val s = state; val repo = s.repository ?: return emptyList(); val pr = s.snapshot?.pr ?: return emptyList()
        return store.list(s.account, repo.slug, pr.number)
    }
    fun save(draft: ReviewDraft) { store.save(draft); change { it.copy(revision = it.revision + 1) } }
    fun remove(draft: ReviewDraft) { store.remove(draft); change { it.copy(revision = it.revision + 1) } }
    fun newDraft(kind: DraftKind, body: String, anchor: LineAnchor? = null, thread: ReviewThread? = null, ai: Boolean = false): ReviewDraft {
        val repo = requireNotNull(state.repository); val snapshot = requireNotNull(state.snapshot) { "Open the published PR before commenting." }; val pr = snapshot.pr
        require(anchor == null || anchor.commit == pr.headSha) { "The published PR changed. Refresh before commenting." }
        require(thread == null || snapshot.threads.any { it.id == thread.id }) { "This thread belongs to a different review." }
        return ReviewDraft(account = state.account, repo = repo.slug, pr = pr.number, kind = kind, anchor = anchor,
            threadId = thread?.id, replyTo = thread?.comments?.firstOrNull()?.id, body = body, aiGenerated = ai)
    }
    private fun requireReviewIdentity(repo: Repository, snapshot: ReviewSnapshot, account: String) {
        val pr = snapshot.pr
        val api = github(repo)
        check(state.repository == repo && state.account == account && api.account() == account) { "GitHub account changed. Reconnect first." }
        val latest = api.pull(repo, pr.number)
        check(latest.headSha == pr.headSha && latest.base == pr.base && latest.head == pr.head && latest.headRepository == pr.headRepository &&
            (snapshot.publishedBaseSha == null || latest.baseSha == snapshot.publishedBaseSha)) {
            "PR #${pr.number} changed. Refresh its published review."
        }
    }
    fun guarded(label: String, suggestion: SuggestionKey? = null, action: (Repository, ReviewSnapshot, Cancellation) -> Unit) {
        if (demo) { message("Demo mode: this action would write to GitHub or your checkout. Use a real repository to run it."); return }
        if (state.offline) { message("Reconnect to GitHub before publishing or changing PR state."); return }
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        val account = state.account
        runTask(label, OperationKind.GENERAL, { token -> git(repo).exclusive {
            requireReviewIdentity(repo, snapshot, account)
            action(repo, snapshot, token)
        } }, committingSuggestion = suggestion) {
            if (label == "Requesting review") reviewerLists.clear()
            if (label == "Publishing comment" || label == "Publishing review") refreshPublishedComments() else refresh()
        }
    }
    private fun refreshPublishedComments() {
        val repo = state.repository ?: return
        val previous = state.snapshot ?: return
        task("Syncing published comments", { token -> ReviewLoader(repo, runner, token).discussion(previous) }) { updated ->
            if (state.repository != repo || state.snapshot?.pr?.number != previous.pr.number || state.snapshot?.pr?.headSha != previous.pr.headSha) return@task
            change { it.copy(snapshot = updated, revision = it.revision + 1) }
        }
    }
    /** Called only after the inline card's explicit single-comment publication confirmation. */
    fun publishSingleComment(id: String) {
        if (state.busy || state.offline || demo) return
        val snapshot = state.snapshot ?: return
        val draft = drafts().firstOrNull { it.id == id } ?: return
        require(draft.kind in setOf(DraftKind.INLINE, DraftKind.REPLY, DraftKind.GENERAL))
        require(draft.state !in setOf(DraftState.PUBLISHED, DraftState.PUBLISHING, DraftState.NEEDS_RECHECK))
        require(draft.anchor == null || draft.anchor.commit == snapshot.pr.headSha) { "Refresh and recheck this comment's location before publishing." }
        val account = state.account
        val expected = if (draft.state == DraftState.DRAFT) draft.ready().also(::save) else draft
        guarded("Publishing comment") { repo, current, _ ->
            PublishService(github(repo), store).publish(repo, current.pr, account, setOf(id), listOf(expected))
        }
    }
    /** The card confirms deletion and keeps its editor mounted until this result arrives. */
    fun changePublishedComment(comment: ReviewComment, body: String?, done: (Result<ReviewComment?>) -> Unit) {
        val repo = state.repository
        val snapshot = state.snapshot
        if (repo == null || snapshot == null || state.busy || state.offline) {
            done(Result.failure(IllegalStateException("Reconnect and wait for the current operation before changing this comment."))); return
        }
        val current = snapshot.threads.flatMap { it.comments }.firstOrNull { it.id == comment.id }
        if (current == null || current.body != comment.body) {
            done(Result.failure(IllegalStateException("This comment changed. Reopen it before editing or deleting."))); return
        }
        val account = state.account
        runTask(if (body == null) "Deleting published comment" else "Saving published comment", OperationKind.GENERAL, { token ->
            runCatching {
                token.check()
                if (demo) error("Demo mode cannot edit or delete comments on GitHub.")
                requireReviewIdentity(repo, snapshot, account)
                val after = PublishedCommentEditing(github(repo), store).change(repo, snapshot.pr.number, account, current, body)
                // Cache refresh is best effort; a confirmed GitHub write must still update the visible card.
                cacheSnapshot(repo, account, snapshot.withPublishedComment(current, after))
                after
            }
        }, failed = { done(Result.failure(it)) }) { result ->
            result.onSuccess { after ->
                val affected = snapshot.threads.filter { thread -> thread.comments.any { it.id == current.id } }.map { it.id }.toSet()
                change { state ->
                    if (state.repository == repo && state.snapshot?.pr?.number == snapshot.pr.number && state.account == account)
                        state.copy(snapshot = state.snapshot.withPublishedComment(current, after), revision = state.revision + 1,
                            assessments = state.assessments - affected, message = if (after == null) "Comment deleted from GitHub." else "Comment updated on GitHub.")
                    else state
                }
            }
            result.onFailure { message(it.message ?: "Could not update the published comment.") }
            done(result)
        }
    }
    fun analyze(threads: List<ReviewThread>, done: () -> Unit = {}, excludeOutdated: Boolean = false) {
        val snapshot = state.snapshot ?: return
        val published = snapshot.threads.filter { candidate -> candidate.comments.isNotEmpty() && (!excludeOutdated || candidate.eligibleForBulkAnalysis) && threads.any { it.id == candidate.id } }
        if (published.isEmpty()) { message(if (excludeOutdated) "There are no current published review conversations to analyze. Outdated comments are skipped." else "There are no published review conversations to analyze."); return }
        withAiOptions(AiAction.ANALYZE, published) { analyzeOnCheckout(published, done, it) }
    }

    private fun analyzeOnCheckout(published: List<ReviewThread>, done: () -> Unit, selection: AiActionOptions) {
        val repo = state.repository ?: return
        val snapshot = state.snapshot ?: return
        val account = state.account
        val stack = reviewedStack(snapshot.pr); val pulls = state.pulls
        runTask("Analyzing ${published.size} review conversations with AI", OperationKind.AI, { cancel ->
            val provider = if (demo) null else aiRunner(repo, selection, stackContext(repo, snapshot.pr, selection, stack, pulls, cancel))
            val errors = mutableListOf<String>()
            published.forEachIndexed { index, thread ->
                cancel.check()
                change { it.copy(analyzingThread = thread.id, message = "Analyzing ${index + 1}/${published.size}: ${thread.path}") }
                runCatching {
                    if (demo) {
                        repeat(4) { cancel.check(); Thread.sleep(100) }
                        (if (index == 0 && selection.checkStack) stack?.let { DemoData.stackAssessment(thread, snapshot.pr, it) } else null) ?: Assessment(thread.id, "Recommended fix", "The request can be null before its fields are accessed.",
                            listOf("${thread.path}:${thread.line ?: 1}"))
                    } else provider!!.analyze(snapshot, thread, cancel) { message("Analyzing ${index + 1}/${published.size} · $it") }
                }.onSuccess { assessment ->
                    edt {
                        if (state.repository == repo && state.account == account && state.snapshot?.pr?.headSha == snapshot.pr.headSha &&
                            state.snapshot?.pr?.number == snapshot.pr.number && state.snapshot?.threads?.any { it == thread } == true) {
                            change { it.copy(assessments = it.assessments + (thread.id to assessment)) }
                        }
                    }
                }.onFailure {
                    if (it is java.util.concurrent.CancellationException || it is ProcessCanceledException) throw it
                    errors.add("${thread.path}: ${it.message}")
                }
            }
            errors
        }, aiProvider = selection.provider) { errors ->
            message(if (errors.isEmpty()) "Analyzed ${published.size} published conversations. Assessments are ready to review."
                else "Feedback analysis completed with issues:\n${errors.joinToString("\n")}")
            if (errors.isNotEmpty()) notifyAiError(selection.provider, errors.joinToString("\n\n"))
            else notify("Feedback analysis complete", "${published.size} review conversations analyzed. Assessments are ready to review.", NotificationType.INFORMATION)
            done()
        }
    }
    fun generateReply(thread: ReviewThread) {
        if (state.busy || state.offline || requireAi() == null) return
        val repo = state.repository ?: return
        val snapshot = state.snapshot ?: return
        val current = snapshot.threads.firstOrNull { it.id == thread.id } ?: return
        val assessment = state.assessments[current.id] ?: return
        val account = state.account
        if (drafts().any { it.threadId == current.id && it.kind == DraftKind.REPLY && it.aiGenerated && it.state != DraftState.PUBLISHED }) {
            message("An AI reply draft already exists for this conversation. Edit or discard it before generating another.")
            return
        }
        aiTask("Generating AI reply", { cancel ->
            change { it.copy(generatingReplyThread = current.id) }
            if (demo) {
                repeat(4) { cancel.check(); Thread.sleep(100) }
                "Thanks for the feedback. I'll review the suggested fix and regression coverage."
            } else aiRunner(repo).generateReply(snapshot, current, assessment, cancel, ::message)
        }) { reply ->
            if (state.repository == repo && state.account == account && state.snapshot?.pr == snapshot.pr &&
                state.snapshot?.threads?.any { it == current } == true && state.assessments[current.id] == assessment) {
                feedbackReplyDraft(account, repo.slug, snapshot.pr.number, current,
                    assessment.copy(suggestedReply = reply), drafts())?.let(::save)
                message("AI reply saved as a private draft.")
            } else message("The review changed during reply generation. Generate the reply again.")
        }
    }

    fun resolveFeedback(thread: ReviewThread) {
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        if (state.busy || state.offline) return
        val current = snapshot.threads.firstOrNull { it.id == thread.id } ?: return
        if (!demo && (if (current.resolved) current.viewerCanUnresolve else current.viewerCanResolve) != true) {
            message("GitHub has not granted permission to ${if (current.resolved) "reopen" else "resolve"} this thread. Refresh to recheck permissions."); return
        }
        val account = state.account
        task(if (current.resolved) "Reopening review thread" else "Resolving review thread", { _ ->
            if (!demo) git(repo).exclusive {
                val api = github(repo)
                check(api.account() == account) { "GitHub account changed. Refresh before updating this thread." }
                requireReviewIdentity(repo, snapshot, account)
                val latest = api.threads(repo, snapshot.pr.number).firstOrNull { it.id == current.id }
                check(latest != null && latest.resolved == current.resolved &&
                    (if (latest.resolved) latest.viewerCanUnresolve else latest.viewerCanResolve) == true) {
                    "The conversation or your permissions changed. Refresh the review."
                }
                api.resolve(latest)
            }
        }) {
            change { state -> if (state.repository == repo && state.snapshot?.pr?.number == snapshot.pr.number)
                state.copy(snapshot = state.snapshot.copy(threads = state.snapshot.threads.map { if (it.id == current.id) it.copy(resolved = !current.resolved) else it })) else state }
        }
    }
    private fun withAiOptions(action: AiAction, threads: List<ReviewThread> = emptyList(), proceed: (AiActionOptions) -> Unit) {
        if (state.busy || state.offline) return
        val provider = requireAi() ?: return
        val repo = state.repository ?: return
        val pr = state.snapshot?.pr ?: return
        val account = state.account
        val saved = dev.prostacked.settings.ReviewContextSettings.get(project).takeIf { action == AiAction.REVIEW }
        val repository = dev.prostacked.settings.RepositoryReviewSettings.get()
        val preferences = dev.prostacked.settings.ProStackedReviewSettings.get(project).state.copy()
        val stack = reviewedStack(pr)
        val trunk = stack?.base ?: pr.base
        val stackPulls = stack?.layers.orEmpty().mapNotNull { it.pr }
        val changed = state.snapshot?.files.orEmpty().flatMap { listOfNotNull(it.path, it.previousPath) }
        val dialog = AiActionDialog(project, repo.root, runner, demo, pr.number, action, threads, provider, AiActionContext(
            saved?.instructions(repo.slug, pr.number).orEmpty(), saved?.paths(repo.slug, pr.number).orEmpty(), saved?.strictScope(repo.slug, pr.number) == true,
            saved?.stackInstructions(repo.slug, pr.number, stackPulls).orEmpty(), stackPulls.size,
            repository.instructions(repo.slug), repository.excluded(repo.slug),
            if (preferences.includeProjectInstructions) "No instruction files found in this repository" else "Repository instruction files are turned off in the AI Review settings") {
            if (demo) listOf("AGENTS.md", ".github/instructions/tests.instructions.md").filter { preferences.includeProjectInstructions }
            else git(repo).let { git -> instructionFiles(git, instructionBase(git, RepositoryGuidance(repo.remote, trunk), pr), preferences, changed).map { it.path }.distinct() }
        }, stack?.let { it.layers.size - 1 } ?: 0)
        if (!dialog.showAndGet()) return
        val current = state.snapshot
        if (state.repository != repo || state.account != account || current == null || current.pr.number != pr.number ||
            current.pr.headSha != pr.headSha || current.pr.base != pr.base || !current.threads.containsAll(threads)) {
            message("The active PR or feedback changed. Open ${action.label} again.")
            return
        }
        val selection = dialog.selection().copy(trunk = trunk)
        repository.setInstructions(repo.slug, selection.repositoryInstructions)
        repository.setExcluded(repo.slug, selection.excludedInstructionFiles)
        if (stackPulls.size > 1) saved?.setStackInstructions(repo.slug, stackPulls, selection.stackInstructions)
        saved?.setInstructions(repo.slug, pr.number, selection.instructions)
        saved?.setPaths(repo.slug, pr.number, selection.attachments)
        saved?.setStrictScope(repo.slug, pr.number, selection.strictScope)
        withReviewCheckout(action.label, true, selection.provider) { proceed(selection) }
    }

    fun reviewWithAi() = withAiOptions(AiAction.REVIEW, proceed = ::reviewOnCheckout)

    private fun reviewOnCheckout(selection: AiActionOptions) {
        val reviewProvider = selection.provider
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        val account = state.account
        val pending = store.list(account, repo.slug, snapshot.pr.number).filter { it.kind == DraftKind.INLINE && it.state != DraftState.PUBLISHED }
        runTask("Reviewing PR with AI", OperationKind.AI_REVIEW, { token ->
            if (demo) {
                // Simulate a short review so the preview demonstrates the running state and cancellation.
                repeat(8) { token.check(); Thread.sleep(100) }
                token.check()
                snapshot.files.mapNotNull { file ->
                    val line = file.patch?.let { DiffAnchors.ranges(it).getValue(DiffSide.RIGHT).minOrNull() } ?: return@mapNotNull null
                    ReviewDraft(account = account, repo = repo.slug, pr = snapshot.pr.number, kind = DraftKind.INLINE,
                        body = "Demo AI review of ${file.path}: verify this change against the PR requirements and regression tests.", aiGenerated = true,
                        anchor = LineAnchor(snapshot.pr.headSha, file.path, DiffSide.RIGHT, line, line))
                }.filter { draft -> pending.none { it.anchor == draft.anchor } }
                    .let { AiReviewOutcome(it, "Demo review covered ${snapshot.files.size} sample files.", "Demo overview: ${snapshot.pr.title}", DemoData.commentChecks(snapshot)) }
            } else aiRunner(repo, selection).let { ai ->
                message("Reading the PR's comments from GitHub…")
                val latest = snapshot.copy(threads = GitHubGateway(repo.root, runner).threads(repo, snapshot.pr.number))
                AiReviewOutcome(ai.review(latest, account, repo, token, pending, ::message), ai.reviewCoverage, ai.reviewSummary, ai.commentChecks)
            }
        }, aiProvider = reviewProvider) { (drafts, coverage, overview, checks) ->
            drafts.forEach(::save)
            applyCommentChecks(repo, account, snapshot, checks)
            val incomplete = coverage.contains("Not inspected")
            val completion = aiReviewCompletion(repo.slug, snapshot.pr.number, drafts.size, incomplete)
            val detail = "$coverage\n${completion.detail}"
            message(detail)
            val title = (if (incomplete) "AI review incomplete — ${drafts.size} findings" else completion.title) +
                if (checks.isEmpty()) "" else ", ${checks.count { !it.status.open }} of ${checks.size} comments settled"
            val openDrafts: () -> Unit = {
                if (state.repository == repo && state.account == account && state.snapshot?.pr?.number == snapshot.pr.number) {
                    showDrafts()
                } else if (state.repository == repo && state.account == account && !state.busy) {
                    openPublished(snapshot.pr, origins[session(snapshot.pr)], null, draftsFirst = true)
                } else message("Open ${repo.slug} as $account to view drafts for PR #${snapshot.pr.number}.")
            }
            val showSummary: () -> Unit = {
                if (!project.isDisposed) AiReviewSummaryDialog(project, repo.slug, snapshot.pr.number, overview, coverage, drafts, openDrafts, reviewProvider, checks, pending.size) { id ->
                    if (state.repository == repo && state.account == account && state.snapshot?.pr?.number == snapshot.pr.number) openConversation(id)
                    else message("Open ${repo.slug} as $account to see the conversations on PR #${snapshot.pr.number}.")
                }.show()
            }
            notify(if (demo) "Demo: $title" else title, detail, if (incomplete) NotificationType.WARNING else NotificationType.INFORMATION,
                actionTitle = "View review summary", action = showSummary)
            SwingUtilities.invokeLater {
                if (!project.isDisposed && state.reviewDetails && state.repository == repo &&
                    state.account == account && state.snapshot?.pr?.number == snapshot.pr.number) showSummary()
            }
        }
    }

    private data class AiReviewOutcome(val drafts: List<ReviewDraft>, val coverage: String, val overview: String, val checks: List<CommentCheck>)

    /** Results stay local: conversations get an assessment and, where it's the user's to answer, a private reply. */
    private fun applyCommentChecks(repo: Repository, account: String, snapshot: ReviewSnapshot, checks: List<CommentCheck>) {
        if (checks.isEmpty()) return
        val saved = store.list(account, repo.slug, snapshot.pr.number)
        checks.forEach { feedbackReplyDraft(account, repo.slug, snapshot.pr.number, it.thread, it.assessment(), saved)?.let(::save) }
        change { current ->
            val shown = current.snapshot
            if (current.repository != repo || current.account != account || shown?.pr?.number != snapshot.pr.number || shown.pr.headSha != snapshot.pr.headSha) return@change current
            // The review may have read conversations that were added since the PR was loaded.
            val added = checks.map { it.thread }.filter { thread -> shown.threads.none { it.id == thread.id } }
            current.copy(snapshot = if (added.isEmpty()) shown else shown.copy(threads = shown.threads + added),
                assessments = current.assessments + checks.associate { it.thread.id to it.assessment() })
        }
    }
    private fun openConversation(threadId: String) {
        val snapshot = state.snapshot ?: return
        val thread = snapshot.threads.firstOrNull { it.id == threadId } ?: return message("This conversation is no longer on the PR.")
        val target = reviewCommentTarget(snapshot, thread)
        val file = target?.let { snapshot.files.firstOrNull { file -> file.path == it.path } }
        if (file != null) openDiff(file, focus = true, target = target) else ThreadDialog(this, thread).show()
    }

    private class FixSessionView(val tab: FixTerminalTab, var outcome: String? = null, var showSummary: (() -> Unit)? = null)
    private val fixSessions = mutableMapOf<String, FixSessionView>()
    fun fixBanner(threadId: String): FixBannerState {
        val session = fixSessions[threadId]
        return FixBannerState(state.activeFixProviders[threadId], threadId in state.waitingFixThreads, state.feedbackFixStatus[threadId],
            session?.outcome, session?.tab?.open == true, session?.showSummary != null)
    }
    fun openFixTerminal(threadId: String) { fixSessions[threadId]?.tab?.show() }
    fun viewFixSummary(threadId: String) { fixSessions[threadId]?.showSummary?.invoke() }

    fun fix(thread: ReviewThread) {
        val current = state.snapshot?.threads?.firstOrNull { it.id == thread.id && it.comments.isNotEmpty() } ?: return
        if (current.id in state.activeFixThreads) return
        withAiOptions(AiAction.FIX, listOf(current)) { fixOnCheckout(current, it) }
    }

    private fun fixOnCheckout(thread: ReviewThread, selection: AiActionOptions) {
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        if (state.busy || state.offline) return
        val current = snapshot.threads.firstOrNull { it.id == thread.id } ?: return
        if (current.id in state.activeFixThreads) return
        if (demo) { message("Demo: Fix opens an interactive AI CLI terminal in your real checkout. Local changes are reviewed in the Commit tool window."); return }
        saveWorkspaceDocuments()
        val fixAccount = state.account
        val stack = reviewedStack(snapshot.pr); val pulls = state.pulls
        val terminalProvider = selection.provider
        runTask("Opening AI fix terminal", OperationKind.AI, { token ->
            change { it.copy(fixingThread = current.id) }
            aiRunner(repo, selection, stackContext(repo, snapshot.pr, selection, stack, pulls, token)).prepareTerminalFix(snapshot, current, token)
        }, aiProvider = terminalProvider) { command ->
            if (state.repository != repo || state.snapshot?.pr?.number != snapshot.pr.number || state.branch != snapshot.pr.head) {
                message("The active PR changed before the terminal opened. Open the PR and retry Fix."); return@runTask
            }
            change { it.copy(activeFixThreads = it.activeFixThreads + current.id, activeFixProviders = it.activeFixProviders + (current.id to terminalProvider)) }
            try {
                fixSessions.remove(current.id)
                val tab = AiFixTerminal.open(project, command, onError = { detail -> notifyAiError(terminalProvider, detail) }, onWaiting = { waiting, watching ->
                    change { it.copy(waitingFixThreads = if (waiting) it.waitingFixThreads + current.id else it.waitingFixThreads - current.id) }
                    if (waiting && !watching) notify("${terminalProvider.label} may need your input",
                        "${repo.slug} · PR #${snapshot.pr.number}. The AI fix is waiting in the terminal.", NotificationType.WARNING,
                        actionTitle = "Open terminal") { openFixTerminal(current.id) }
                }, onFinished = { reported ->
                    val summary = terminalFixSummary(command.completionFile) ?: TerminalFixSummary("completed")
                    val elsewhere = reported == "completed" && stack?.layers?.any { it.branch == summary.fixedInLayer && it.pr != snapshot.pr.number } == true
                    val outcome = if (elsewhere) "elsewhere" else reported
                    val showSummary: (() -> Unit)? = if (reported != "completed") null else {
                        { if (!project.isDisposed) FixSummaryDialog(project, repo.slug, snapshot.pr.number, summary, ::openLocalChanges, terminalProvider).show() }
                    }
                    fixSessions[current.id]?.let { it.outcome = outcome; it.showSummary = showSummary }
                    val status = when (outcome) {
                        "completed" -> "AI fix finished. Review and test it."
                        "elsewhere" -> "AI found this fixed in another layer."
                        "failed" -> "AI fix did not finish. Check the terminal."
                        else -> "AI session ended without a result. Check your local changes."
                    }
                    change { it.copy(activeFixThreads = it.activeFixThreads - current.id, activeFixProviders = it.activeFixProviders - current.id, waitingFixThreads = it.waitingFixThreads - current.id,
                        feedbackFixStatus = it.feedbackFixStatus + (current.id to status)) }
                    if (showSummary != null) {
                        LocalFileSystem.getInstance().refresh(true)
                        com.intellij.openapi.vcs.changes.VcsDirtyScopeManager.getInstance(project).markEverythingDirty()
                        notify(if (elsewhere) "Already fixed in another layer" else "AI fix finished", "${repo.slug} · PR #${snapshot.pr.number}. " +
                            if (elsewhere) "See ${summary.fixedInLayer}. To fix it here anyway, run Fix again without checking other layers." else "The fix summary is ready.", NotificationType.INFORMATION,
                            actionTitle = "View fix summary", action = showSummary)
                        // Recheck after dispatch: the user may navigate while the completion event is handled.
                        SwingUtilities.invokeLater {
                            if (!project.isDisposed && state.repository == repo && state.account == fixAccount &&
                                state.reviewDetails && state.snapshot?.pr?.number == snapshot.pr.number) showSummary()
                        }
                    }
                })
                fixSessions[current.id] = FixSessionView(tab)
            } catch (error: Throwable) {
                change { it.copy(activeFixThreads = it.activeFixThreads - current.id, activeFixProviders = it.activeFixProviders - current.id, waitingFixThreads = it.waitingFixThreads - current.id) }
                throw error
            }
            val status = "AI fix is active in the terminal. A fix summary will appear when the AI reports completion."
            change { it.copy(feedbackFixStatus = it.feedbackFixStatus + (current.id to status), message = status) }
        }
    }
    /** Rebasing happens in the stack view; every other step starts at the layer that has the code. */
    fun openAssessedLayer(threadId: String) {
        val finding = state.assessments[threadId]?.layer ?: return
        val pr = state.snapshot?.pr ?: return
        val stack = reviewedStack(pr) ?: return
        val rebase = finding.fixed && !finding.above
        val layer = stack.layers.firstOrNull { it.branch == finding.branch }
        if (!rebase && layer?.pr != null) reviewLayer(stack, layer) else openStack(stack, if (rebase) pr.head else finding.branch)
    }
    fun dismissAssessment(threadId: String) { change { it.copy(assessments = it.assessments - threadId) } }
    fun activateEditor() {
        if (state.snapshot == null) return
        val kind = lastEditor ?: if (state.selectedDiffPath == null) ReviewTabKind.SUMMARY else ReviewTabKind.DIFF
        openTab(kind, false)
    }
    var lastEditor: ReviewTabKind? = null
    fun closeEditors() {
        if (!project.isDisposed) editorFiles.values.toList().forEach { FileEditorManager.getInstance(project).closeFile(it) }
    }
    override fun dispose() { disposed = true; aiSettings.disconnect(); tabs = null; stackTerminal?.finish("Project closed; operation cancelled. Inspect any partial changes."); stackTerminal = null; cancelBackgroundRefresh(); cancellation.cancel(); scope.cancel(); listeners.clear(); editorFiles.clear() }
    companion object { fun get(project: Project) = project.getService(WorkspaceHost::class.java).home }
}

enum class OperationKind(val ai: Boolean) {
    GENERAL(false),
    /** Switches the working tree; other tabs must not change the checkout meanwhile. */
    CHECKOUT(false),
    AI(true),
    AI_REVIEW(true),
}

/** Bridges coroutine cancellation (e.g. the IDE progress indicator's stop button) to blocking work that polls [token]. */
internal suspend fun <T> cancellableBy(token: Cancellation, work: () -> T): T = coroutineScope {
    token.check()
    val finished = java.util.concurrent.atomic.AtomicBoolean()
    val watcher = launch { try { awaitCancellation() } finally { if (!finished.get()) token.cancel() } }
    try { work() } finally { finished.set(true); watcher.cancel() }
}
