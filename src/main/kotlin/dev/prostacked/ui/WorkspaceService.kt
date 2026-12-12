package dev.prostacked.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.fileEditor.FileEditorManager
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

internal data class WorkspaceState(
    val repository: Repository? = null, val account: String = "", val pulls: List<PullRequest> = emptyList(),
    val stacks: List<PrStack> = emptyList(), val snapshot: ReviewSnapshot? = null, val stack: PrStack? = null,
    val branch: String = "", val busy: Boolean = false, val message: String = "Choose a repository, then refresh.",
    val assessments: Map<String, Assessment> = emptyMap(), val revision: Int = 0, val offline: Boolean = false,
    val reviewDetails: Boolean = false, val selectedDiffPath: String? = null, val creatingPr: Boolean = false,
    val reviewCommentTarget: ReviewCommentTarget? = null,
    val aiReviewRunning: Boolean = false,
    val openingPr: PullRequest? = null,
    val analyzingThread: String? = null, val fixingThread: String? = null,
    val attachingContext: Boolean = false,
    val feedbackFixStatus: Map<String, String> = emptyMap(),
    val stackDetails: StackDetails? = null, val stackDetailsError: String? = null,
    val operationLabel: String? = null, val stackFeedback: StackOperationFeedback? = null,
)

@Service(Service.Level.PROJECT)
internal class WorkspaceService(val project: Project) : Disposable {
    val demo = java.lang.Boolean.getBoolean("prostacked.demo")
    val runner = ProcessRunner { dev.prostacked.settings.ProStackedToolSettings.get().state.overrides() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArrayList<(WorkspaceState) -> Unit>()
    private var cancellation = Cancellation()
    @Volatile var state = WorkspaceState(); private set
    val dataDir: Path = Path.of(PathManager.getSystemPath(), "prostacked", if (demo) "demo" else "live")
    private val cache = WorkspaceCache(dataDir.resolve("workspaces"))
    val store = ReviewStore(dataDir.resolve("drafts"))
    private val editorFiles = mutableMapOf<ReviewTabKey, ReviewVirtualFile>()
    private val demoViewedFiles = mutableMapOf<Int, MutableSet<String>>()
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
    fun copilot(repo: Repository = requireNotNull(state.repository)) = CopilotRunner(repo.root, runner, dataDir.resolve("fixes/${key(repo.root)}.json"),
        dev.prostacked.settings.ProStackedReviewSettings.get(project).state.copy(),
        dev.prostacked.settings.ProStackedToolSettings.get().state.options().copy(),
        state.snapshot?.pr?.let { dev.prostacked.settings.ReviewContextSettings.get(project).path(repo.slug, it.number) }
            ?.let { ReviewAttachment.read(Path.of(it)) }, dev.prostacked.settings.ProStackedToolSettings.get().state.provider)
    fun feedbackAi(repo: Repository = requireNotNull(state.repository)): AiFeedbackProvider = copilot(repo)
    fun roots(): List<Path> = GitRepositoryManager.getInstance(project).repositories.map { Path.of(it.root.path) }
        .ifEmpty { listOfNotNull(project.basePath?.let(Path::of)) }
    fun listen(listener: (WorkspaceState) -> Unit): () -> Unit { listeners.add(listener); listener(state); return { listeners.remove(listener) } }
    private fun edt(block: () -> Unit) { if (SwingUtilities.isEventDispatchThread()) block() else ApplicationManager.getApplication().invokeLater { if (!project.isDisposed) block() } }
    fun change(transform: (WorkspaceState) -> WorkspaceState) = edt { state = transform(state); listeners.forEach { it(state) } }
    fun message(text: String) = change { it.copy(message = text) }
    fun attachReviewContext(repo: Repository, pr: Int, path: Path) {
        runTask("Attaching AI review context", false, { token ->
            ReviewAttachment.read(path).also { token.check() }
        }, attachingContext = true) { attachment ->
            dev.prostacked.settings.ReviewContextSettings.get(project).set(repo.slug, pr, attachment.path.toString())
            val detail = "${attachment.name} attached to ${repo.slug} #$pr. It will be included in subsequent AI requests."
            message(detail)
            notify("AI context attached", detail, NotificationType.INFORMATION)
        }
    }
    private fun notifyAiError(provider: AiProvider, detail: String) {
        val feedback = aiFailureFeedback(provider, detail)
        val notification = NotificationGroupManager.getInstance().getNotificationGroup("ProStacked")
            .createNotification(feedback.title, StringUtil.escapeXmlEntities(feedback.detail.substringBefore("\n\nDiagnostics:").take(1000)).replace("\n", "<br>"), NotificationType.ERROR)
        notification.addAction(NotificationAction.createSimple("View details") {
            if (!project.isDisposed) AiErrorDetails(project, feedback.title, feedback.detail).show()
        })
        notification.addAction(NotificationAction.createSimple("AI Settings") {
            com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(project, dev.prostacked.settings.ProStackedConfigurable::class.java)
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
    fun <T> task(label: String, work: (Cancellation) -> T, done: (T) -> Unit = {}) = runTask(label, false, work, done = done)
    fun reportStackFeedback(feedback: StackOperationFeedback) {
        change { it.copy(stackFeedback = feedback) }
        notify(if (demo) "Demo: ${feedback.title}" else feedback.title,
            if (demo) "${feedback.detail}\nNo Git or GitHub changes were made." else feedback.detail,
            when (feedback.kind) {
                StackFeedbackKind.INFORMATION -> NotificationType.INFORMATION
                StackFeedbackKind.WARNING -> NotificationType.WARNING
                StackFeedbackKind.ERROR -> NotificationType.ERROR
            }, "View details") { showText(project, feedback.title, feedback.detail + "\n\n" + feedback.output) }
    }
    fun stackActionUnavailable(detail: String) = reportStackFeedback(StackOperationFeedback(
        "Stack action unavailable", detail, StackFeedbackKind.WARNING,
        repository = state.repository?.slug.orEmpty(), stack = state.stack))
    fun <T> stackTask(label: String, work: (Cancellation) -> T, stack: PrStack? = state.stack, done: (T) -> Unit = {}) {
        if (state.busy) return
        val repo = state.repository
        var paused = false
        change { it.copy(stackFeedback = null) }
        runTask(label, false, { token ->
            try { work(token) } finally {
                paused = !demo && repo != null && stack != null && runCatching { stackRebaseInProgress(git(repo), stack) }.getOrDefault(false)
            }
        }, notifyOutcome = false, failed = { error ->
            reportStackFeedback(stackFailureFeedback(label, error, paused).copy(repository = repo?.slug.orEmpty(), stack = stack))
            if (state.repository == repo) state.stack?.let(::refreshStackDetails)
        }) { value ->
            val feedback = if (value is StackSubmissionResult) stackSubmissionFeedback(value, paused)
                else if (value is StackRemovalResult) stackRemovalFeedback(value)
                else stackSuccessFeedback(label, (value as? String).orEmpty(), paused)
            reportStackFeedback(feedback.copy(repository = repo?.slug.orEmpty(), stack = stack))
            done(value)
        }
    }
    private fun <T> runTask(label: String, aiReview: Boolean, work: (Cancellation) -> T, openingPr: PullRequest? = null, failed: (Throwable) -> Unit = {}, attachingContext: Boolean = false, notifyOutcome: Boolean = true, done: (T) -> Unit = {}) {
        if (state.busy) { message("Wait for the current operation, or cancel it first."); return }
        cancelBackgroundRefresh()
        cancellation = Cancellation(); val token = cancellation
        val repository = state.repository?.slug.orEmpty()
        val pullNumber = state.snapshot?.pr?.number
        val aiProvider = dev.prostacked.settings.ProStackedToolSettings.get().state.provider
        val aiOperation = aiReview || label.startsWith("Analyzing") || label == "Opening AI fix terminal" || label == "Generating PR description"
        change { it.copy(busy = true, operationLabel = label, aiReviewRunning = aiReview, attachingContext = attachingContext, openingPr = openingPr, snapshot = if (openingPr != null) null else it.snapshot, reviewDetails = if (openingPr != null) true else it.reviewDetails, message = label) }
        scope.launch {
            // Keep the existing ProStacked Cancel action: blocking CLI work checks its token.
            // Disabling cancellation in the IDE indicator avoids a second cancellation mechanism.
            val result = runCatching {
                withBackgroundProgress(project, label, cancellable = false) { token.check(); work(token) }
            }
            val actualBranch = if (demo) null else state.repository?.let { runCatching { git(it).branch() }.getOrNull() }
            edt {
                change { it.copy(busy = false, operationLabel = null, aiReviewRunning = false, attachingContext = false, analyzingThread = null, fixingThread = null, message = result.exceptionOrNull()?.message ?: "$label — complete") }
                if (actualBranch != null && actualBranch != state.branch) change { it.copy(branch = actualBranch, snapshot = it.snapshot?.takeIf { snap -> snap.pr.head == actualBranch }, assessments = emptyMap()) }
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
                        if (aiOperation) notifyAiError(aiProvider, it.message ?: "Could not open the AI result.")
                        else notify("Operation completed; view update failed", it.message ?: "Refresh ProStacked to update the view.", NotificationType.WARNING)
                    }
                }, onFailure = { error ->
                    failed(error)
                    val cancelled = error is java.util.concurrent.CancellationException || error is ProcessCanceledException
                    if (notifyOutcome && aiOperation && !cancelled) notifyAiError(aiProvider, error.message ?: "The AI operation failed.")
                    else if (notifyOutcome) notify(if (cancelled) "$label cancelled" else "$label failed",
                        error.message ?: if (cancelled) "Inspect any partial changes before retrying." else "The operation could not be completed.",
                        if (cancelled) NotificationType.INFORMATION else NotificationType.ERROR)
                })
                LocalFileSystem.getInstance().refresh(true)
            }
        }
    }
    fun cancel() { cancellation.cancel(); message("Cancelling… any partial code changes remain available for inspection.") }
    fun connect(root: Path) {
        if (demo) { change { DemoData.state(root) }; return }
        task("Loading GitHub pull requests", { _ ->
            val cached = cache.read(root)
            try {
                val api = GitHubGateway(root, runner); val repo = api.repository(); val account = api.account()
                val pulls = api.pulls(repo)
                val remoteStacks = runCatching { StackGateway(repo, runner, api).remote() }.getOrDefault(emptyList())
                val stacks = cache.mergeStacks(remoteStacks, cached?.stacks.orEmpty())
                cache.write(repo, account, pulls, stacks)
                WorkspaceState(repo, account, pulls, stacks, branch = runCatching { GitWorkspace(root, runner).branch() }.getOrDefault("Detached HEAD"), message = "Double-click a PR to check out and review.")
            } catch (e: Exception) {
                if (cached == null) throw e
                WorkspaceState(Repository(root, cached.owner, cached.name, cached.remote), cached.account, cached.pulls, cached.stacks,
                    branch = runCatching { GitWorkspace(root, runner).branch() }.getOrDefault("Detached HEAD"), offline = true,
                    message = "Offline cache · ${e.message}. Private drafts remain available; reconnect before publishing.")
            }
        }) { loaded -> change { loaded }; startWatcher() }
    }
    fun rememberStack(stack: PrStack, branch: String) {
        val repo = state.repository ?: return
        val stacks = state.stacks.filterNot { sameStack(it, stack) } + stack
        cache.write(repo, state.account, state.pulls, stacks)
        change { it.copy(stacks = stacks, stack = stack, snapshot = null, branch = branch) }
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
                    it.copy(branch = branch, snapshot = null, assessments = emptyMap(), message = "Checked out: $branch. Open its PR from Pull Requests to review.")
                }
            }
        }
    }
    fun cancelBackgroundRefresh() { backgroundRefresh?.cancel(); backgroundRefresh = null }

    /** Refresh only browser data: keep the open review, editors, drafts, and foreground status intact. */
    fun refreshInBackground(all: Boolean, stillVisible: () -> Boolean) {
        val before = state; val repo = before.repository ?: return
        if (demo || before.busy || before.offline || backgroundRefresh != null || !stillVisible()) return
        val token = Cancellation(); backgroundRefresh = token
        scope.launch {
            val result = runCatching {
                val readRunner = object : ProcessRunner() {
                    override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                                     timeout: java.time.Duration, onLine: (String) -> Unit): CommandResult =
                        runner.run(root, arguments, input, token, timeout, onLine)
                }
                val api = GitHubGateway(repo.root, readRunner)
                val pulls = api.pulls(repo, if (all) "all" else "open")
                token.check()
                // Some GitHub hosts do not expose stacks; retain the last known stack list on failure.
                val stacks = runCatching { cache.mergeStacks(StackGateway(repo, readRunner, api).remote(), before.stacks) }
                    .getOrDefault(before.stacks)
                token.check()
                pulls to stacks
            }
            edt {
                if (backgroundRefresh === token) {
                    backgroundRefresh = null
                    if (stillVisible()) result.onSuccess { (pulls, stacks) ->
                        val next = refreshedWorkspaceLists(before, state, pulls, stacks)
                        if (next != state) change { next }
                    }
                }
                // A transient read failure keeps the current lists; the next visible tick retries.
            }
        }
    }

    fun refresh(all: Boolean = false, includeStacks: Boolean = true) {
        val repo = state.repository ?: return
        if (demo) { message("Demo data · no GitHub requests or branch changes"); return }
        if (state.offline) { connect(repo.root); return }
        var stackReadError: String? = null
        task(if (includeStacks) "Refreshing pull requests and stacks" else "Refreshing pull requests", { _ ->
            val api = github(repo)
            val pulls = api.pulls(repo, if (all) "all" else "open")
            val stacks = if (includeStacks) cache.mergeStacks(runCatching { stackGateway(repo).remote() }
                .onFailure { stackReadError = it.message ?: "GitHub stack data is unavailable." }.getOrDefault(state.stacks), state.stacks) else state.stacks
            cache.write(repo, state.account, pulls, stacks)
            val old = state.snapshot
            val snapshot = if (old != null && git(repo).branch() == old.pr.head) load(repo, old.pr.number) else null
            Triple(pulls, stacks, snapshot)
        }) { (prs, stacks, snapshot) ->
            val selected = state.stack?.let { previous -> stacks.firstOrNull { sameStack(it, previous) } }
            change { it.copy(pulls = prs, stacks = stacks, snapshot = snapshot, stack = selected, revision = it.revision + 1) }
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
    private fun load(repo: Repository, number: Int, checkoutPr: PullRequest? = null,
                     token: Cancellation = Cancellation(), progress: (String) -> Unit = {}): ReviewSnapshot {
        val snapshot = ReviewLoader(repo, runner, token).load(number, checkoutPr, progress)
        store.invalidate(state.account, repo.slug, number, snapshot.pr.headSha)
        Files.createDirectories(dataDir.resolve("cache"))
        Files.writeString(dataDir.resolve("cache/${key(repo.root)}-$number.json"), json.toJson(snapshot))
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
    fun openReview(pr: PullRequest) {
        val repo = state.repository ?: return
        runTask("Opening PR #${pr.number}…", false, { token ->
            if (demo) {
                repeat(4) { token.check(); Thread.sleep(100) }
                token.check()
                return@runTask DemoData.snapshot(pr).let { it.copy(files = it.files.map { file -> file.copy(viewed = demoViewedFiles[pr.number]?.contains(file.path) == true) }) }
            }
            // Select the loading page before saving documents or starting network work.
            ApplicationManager.getApplication().invokeAndWait {
                com.intellij.openapi.application.WriteIntentReadAction.run {
                    com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments()
                }
            }
            token.check()
            if (state.offline) {
                message("Opening cached review…")
                if (git(repo).branch() != pr.head) git(repo).checkoutBranch(pr.head)
                val path = dataDir.resolve("cache/${key(repo.root)}-${pr.number}.json")
                check(Files.exists(path)) { "This PR has not been cached. Reconnect to load its review." }
                val cached = json.fromJson(Files.readString(path), ReviewSnapshot::class.java)
                git(repo).ensureBranch(cached.pr)
                token.check()
                return@runTask cached.copy(localHead = git(repo).head())
            }
            message("Fetching PR #${pr.number}…")
            val fresh = ReviewLoader(repo, runner, token).pull(pr.number)
            token.check(); message("Checking out ${fresh.head}…")
            git(repo).checkout(fresh, repo, token)
            load(repo, pr.number, fresh, token, ::message)
        }, openingPr = pr) { snapshot ->
            // Back cancels navigation even if a request completes before cancellation reaches the CLI.
            if (state.openingPr?.number != pr.number || state.repository != repo) return@runTask
            change { it.copy(snapshot = snapshot, openingPr = null, stack = null, branch = snapshot.pr.head, assessments = emptyMap(), reviewDetails = true, selectedDiffPath = null) }; openSummary()
        }
    }
    fun openStack(stack: PrStack) {
        change { it.copy(stack = stack, stackDetails = null, stackDetailsError = null) }
        refreshStackDetails(stack)
    }
    fun backToStacks() { change { it.copy(stack = null, stackDetails = null, stackDetailsError = null) } }
    fun refreshStackDetails(stack: PrStack) {
        val repo = state.repository ?: return
        if (state.busy || state.stack?.let { sameStack(it, stack) } != true) return
        if (demo) {
            val details = StackDetails(stack, stack.layers.mapIndexed { index, layer ->
                val pr = state.pulls.firstOrNull { it.number == layer.pr }
                StackLayerDetails(layer, pr?.draft, 12 + index * 9, index, pr?.checksStatus.orEmpty(), index == 0)
            }, state.branch)
            change { it.copy(stackDetails = details, stackDetailsError = null) }; return
        }
        change { it.copy(stackDetailsError = null) }
        runTask("Loading stack details", false, { token -> StackDetailsLoader(repo, runner, token).load(stack) },
            failed = { error -> if (state.stack?.let { sameStack(it, stack) } == true) change { it.copy(stackDetailsError = error.message) } }) { details ->
            if (state.repository == repo && state.stack?.let { sameStack(it, stack) } == true)
                change { it.copy(stack = stack, stackDetails = details, stackDetailsError = null) }
        }
    }
    fun forgetStack(stack: PrStack) {
        val repo = state.repository ?: return
        val remaining = state.stacks.filterNot { sameStack(it, stack) }
        cache.write(repo, state.account, state.pulls, remaining)
        change { it.copy(stacks = remaining, stack = null, stackDetails = null, stackDetailsError = null) }
    }
    fun checkoutLayer(layer: StackLayer) {
        val repo = state.repository ?: return
        if (!demo) saveWorkspaceDocuments()
        stackTask("Checking out ${layer.branch}", { token ->
            if (demo) layer.branch else {
                if (layer.branch in git(repo).branches()) git(repo).checkoutBranch(layer.branch)
                else stackGateway(repo).checkout(layer, token)
                git(repo).branch()
            }
        }) { branch ->
            change { it.copy(branch = branch, snapshot = null, assessments = emptyMap(), message = "Checked out $branch. Open its PR from Pull Requests to review.") }
            state.stack?.let(::refreshStackDetails)
        }
    }
    fun backToPullRequests() {
        if (state.openingPr != null && state.busy) cancel()
        change { it.copy(reviewDetails = false, openingPr = null, creatingPr = false) }
    }
    fun pullCreation(repo: Repository) = PullRequestCreation(repo, runner, github(repo))
    fun createPullRequest(repo: Repository, request: PullCreationRequest, complete: () -> Unit, onExisting: (PullRequest) -> Unit = {}) {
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
                } else pullCreation(repo).create(request, token)
            } catch (existing: ExistingPullRequestException) {
                PullCreationResult(existing.pullRequest, emptyList(), created = false)
            }
        }) { result ->
            if (!result.created) {
                onExisting(result.pr)
                message("A pull request already exists: #${result.pr.number}. Open it or select different branches.")
                return@task
            }
            complete()
            change { it.copy(creatingPr = false, pulls = listOf(result.pr) + it.pulls.filterNot { old -> old.number == result.pr.number }) }
            notify(if (demo) "Demo pull request created" else "Pull request #${result.pr.number} created",
                (listOf("${repo.slug} · ${result.pr.title}") + result.warnings).joinToString("\n"),
                if (result.warnings.isEmpty()) NotificationType.INFORMATION else NotificationType.WARNING,
                "Open pull request") { if (state.repository == repo) openReview(result.pr) }
        }
    }
    fun setFileViewed(tab: ReviewTabKey, path: String, viewed: Boolean) {
        val snapshot = state.snapshotFor(tab) ?: return
        val repo = state.repository ?: return
        val file = snapshot.files.firstOrNull { it.path == path } ?: return
        if (state.busy || state.offline || file.viewed == null) return
        fun apply() = change { current ->
            val active = current.snapshotFor(tab)
            if (active?.pr?.headSha != snapshot.pr.headSha) current else current.copy(
                snapshot = active.copy(files = active.files.map { if (it.path == path) it.copy(viewed = viewed) else it }),
                revision = current.revision + 1)
        }
        if (demo) {
            val marked = demoViewedFiles.getOrPut(snapshot.pr.number) { mutableSetOf() }
            if (viewed) marked.add(path) else marked.remove(path)
            apply(); return
        }
        task(if (viewed) "Marking file viewed" else "Marking file unviewed", { _ ->
            git(repo).exclusive {
                git(repo).ensureBranch(snapshot.pr)
                val api = github(repo)
                check(api.account() == state.account) { "GitHub account changed. Reconnect first." }
                check(api.pull(repo, snapshot.pr.number).headSha == snapshot.pr.headSha) { "PR changed. Refresh before marking this file viewed." }
                api.viewed(snapshot.pr, path, viewed)
                val updated = snapshot.copy(files = snapshot.files.map { if (it.path == path) it.copy(viewed = viewed) else it })
                Files.createDirectories(dataDir.resolve("cache"))
                Files.writeString(dataDir.resolve("cache/${key(repo.root)}-${snapshot.pr.number}.json"), json.toJson(updated))
            }
        }) { apply() }
    }
    fun openSummary() { change { it.copy(reviewDetails = true) }; openTab(ReviewTabKind.SUMMARY) }
    fun openReviewThread(thread: ReviewThread) {
        val snapshot = state.snapshot ?: return
        val current = snapshot.threads.firstOrNull { it.id == thread.id } ?: return
        val file = snapshot.files.firstOrNull { it.path == current.path }
        if (file == null) { message("${current.path} is no longer in this PR's changed files."); return }
        openDiff(file, focus = true, target = reviewCommentTarget(snapshot, current))
    }
    fun openDiff(file: ChangedFile, focus: Boolean = false, target: ReviewCommentTarget? = null) {
        val snapshot = state.snapshot ?: return
        if (snapshot.files.none { it.path == file.path }) return
        change { it.copy(selectedDiffPath = file.path, reviewDetails = true, reviewCommentTarget = target) }
        openTab(ReviewTabKind.DIFF, focus)
    }
    private fun openTab(kind: ReviewTabKind, focus: Boolean = true) = edt {
        val repo = state.repository ?: return@edt
        val pr = if (kind == ReviewTabKind.STACK) null else state.snapshot?.pr ?: return@edt
        val key = ReviewTabKey(repo.root.toString(), repo.slug, pr?.number, kind)
        val file = editorFiles.getOrPut(key) { ReviewVirtualFile(key, pr) }
        WriteIntentReadAction.run { FileEditorManager.getInstance(project).openFile(file, focus) }
    }
    fun loadDiff(snapshot: ReviewSnapshot, file: ChangedFile, done: (Result<Pair<String, String>>) -> Unit): Job {
        val repo = requireNotNull(state.repository)
        return scope.launch {
            val result = runCatching {
                if (demo) DemoData.contents(file)
                else {
                    git(repo).ensureBranch(snapshot.pr)
                    diffContents(repo, snapshot, file)
                }
            }
            if (isActive) edt { done(result) }
        }
    }
    fun diffContents(repo: Repository, snapshot: ReviewSnapshot, file: ChangedFile): Pair<String, String> {
        val name = key(Path.of("${repo.slug}/${snapshot.pr.baseSha}/${snapshot.pr.headSha}/${file.path}"))
        val path = dataDir.resolve("contents/$name.json")
        if (Files.exists(path)) {
            val content = com.google.gson.JsonParser.parseString(Files.readString(path)).obj()
            return content.str("before") to content.str("after")
        }
        check(!state.offline) { "This file was not cached. Reconnect to load its published diff." }
        val api = github(repo)
        val before = if (file.status == "added") "" else api.content(repo, file.previousPath ?: file.path, snapshot.pr.baseSha)
        val after = if (file.status == "removed") "" else api.content(repo, file.path, snapshot.pr.headSha)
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
        val repo = requireNotNull(state.repository); val snapshot = requireNotNull(state.snapshot) { "The checkout changed. Reopen this PR before commenting." }; val pr = snapshot.pr
        require(anchor == null || anchor.commit == pr.headSha) { "The published PR changed. Refresh before commenting." }
        require(thread == null || snapshot.threads.any { it.id == thread.id }) { "This thread belongs to a different review." }
        return ReviewDraft(account = state.account, repo = repo.slug, pr = pr.number, kind = kind, anchor = anchor,
            threadId = thread?.id, replyTo = thread?.comments?.firstOrNull()?.id, body = body, aiGenerated = ai)
    }
    fun guarded(label: String, action: (Repository, ReviewSnapshot, Cancellation) -> Unit) {
        if (demo) { message("Demo mode: this action would write to GitHub or your checkout. Use a real repository to run it."); return }
        if (state.offline) { message("Reconnect to GitHub before publishing or changing PR state."); return }
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        task(label, { token -> git(repo).exclusive { git(repo).ensureBranch(snapshot.pr); check(github(repo).account() == state.account) { "GitHub account changed. Reconnect first." }; action(repo, snapshot, token) } }) {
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
        if (draft.state == DraftState.DRAFT) save(draft.ready())
        guarded("Publishing comment") { repo, current, _ ->
            PublishService(github(repo), store).publish(repo, current.pr, state.account, setOf(id))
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
        runTask(if (body == null) "Deleting published comment" else "Saving published comment", false, { token ->
            runCatching {
                token.check()
                if (demo) error("Demo mode cannot edit or delete comments on GitHub.")
                val after = PublishedCommentEditing(github(repo), store).change(repo, snapshot.pr.number, account, current, body)
                // Cache refresh is best effort; a confirmed GitHub write must still update the visible card.
                runCatching { Files.writeString(dataDir.resolve("cache/${key(repo.root)}-${snapshot.pr.number}.json"),
                    json.toJson(snapshot.withPublishedComment(current, after))) }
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
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        if (state.busy || state.offline) return
        val account = state.account
        val published = snapshot.threads.filter { candidate -> candidate.comments.isNotEmpty() && (!excludeOutdated || candidate.eligibleForBulkAnalysis) && threads.any { it.id == candidate.id } }
        if (published.isEmpty()) { message(if (excludeOutdated) "There are no current published review conversations to analyze. Outdated comments are skipped." else "There are no published review conversations to analyze."); return }
        task("Analyzing ${published.size} review conversations with AI", { cancel ->
            val provider = if (demo) null else feedbackAi(repo)
            val errors = mutableListOf<String>()
            published.forEachIndexed { index, thread ->
                cancel.check()
                change { it.copy(analyzingThread = thread.id, message = "Analyzing ${index + 1}/${published.size}: ${thread.path}") }
                runCatching {
                    if (demo) {
                        repeat(4) { cancel.check(); Thread.sleep(100) }
                        Assessment(thread.id, "Recommended fix", "The request can be null before its fields are accessed.",
                            listOf("${thread.path}:${thread.line ?: 1}"), "Thanks for catching this. I'll add an explicit null guard and a regression test.")
                    } else provider!!.analyze(snapshot, thread, cancel) { message("Analyzing ${index + 1}/${published.size} · $it") }
                }.onSuccess { assessment ->
                    edt {
                        if (state.repository == repo && state.account == account && state.snapshot?.pr?.headSha == snapshot.pr.headSha &&
                            state.snapshot?.pr?.number == snapshot.pr.number && state.snapshot?.threads?.any { it == thread } == true) {
                            change { it.copy(assessments = it.assessments + (thread.id to assessment)) }
                            feedbackReplyDraft(account, repo.slug, snapshot.pr.number, thread, assessment, drafts())?.let(::save)
                        }
                    }
                }.onFailure {
                    if (it is java.util.concurrent.CancellationException || it is ProcessCanceledException) throw it
                    errors.add("${thread.path}: ${it.message}")
                }
            }
            errors
        }) { errors ->
            message(if (errors.isEmpty()) "Analyzed ${published.size} published conversations. AI reply drafts are saved locally; existing drafts were preserved."
                else "Feedback analysis completed with issues:\n${errors.joinToString("\n")}")
            if (errors.isNotEmpty()) notifyAiError(dev.prostacked.settings.ProStackedToolSettings.get().state.provider, errors.joinToString("\n\n"))
            else notify("Feedback analysis complete", "${published.size} review conversations analyzed. Reply drafts are ready to review.", NotificationType.INFORMATION)
            done()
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
                git(repo).ensureBranch(snapshot.pr)
                val api = github(repo)
                check(api.account() == account) { "GitHub account changed. Refresh before updating this thread." }
                api.resolve(current)
            }
        }) {
            change { state -> if (state.repository == repo && state.snapshot?.pr?.number == snapshot.pr.number)
                state.copy(snapshot = state.snapshot.copy(threads = state.snapshot.threads.map { if (it.id == current.id) it.copy(resolved = !current.resolved) else it })) else state }
        }
    }
    fun reviewWithAi() {
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        val account = state.account
        runTask("Reviewing PR with AI", true, { token ->
            if (demo) {
                // Simulate a short review so the preview demonstrates the running state and cancellation.
                repeat(8) { token.check(); Thread.sleep(100) }
                token.check()
                snapshot.files.mapNotNull { file ->
                    val line = file.patch?.let { DiffAnchors.ranges(it).getValue(DiffSide.RIGHT).minOrNull() } ?: return@mapNotNull null
                    ReviewDraft(account = account, repo = repo.slug, pr = snapshot.pr.number, kind = DraftKind.INLINE,
                        body = "Demo AI review of ${file.path}: verify this change against the PR requirements and regression tests.", aiGenerated = true,
                        anchor = LineAnchor(snapshot.pr.headSha, file.path, DiffSide.RIGHT, line, line))
                } to "Demo review covered ${snapshot.files.size} sample files."
            } else copilot(repo).let { ai -> ai.review(snapshot, account, repo, token, ::message) to ai.reviewCoverage }
        }) { (drafts, coverage) ->
            drafts.forEach(::save)
            val incomplete = coverage.contains("Not inspected")
            val completion = aiReviewCompletion(repo.slug, snapshot.pr.number, drafts.size, incomplete)
            val detail = "$coverage\n${completion.detail}"
            message(detail)
            val title = if (incomplete) "AI review incomplete — ${drafts.size} findings" else completion.title
            notify(if (demo) "Demo: $title" else title, detail, if (incomplete) NotificationType.WARNING else NotificationType.INFORMATION,
                actionTitle = "Review comments".takeIf { drafts.isNotEmpty() }, action = {
                    val key = ReviewTabKey(repo.root.toString(), repo.slug, snapshot.pr.number, ReviewTabKind.DIFF)
                    val current = state.snapshotFor(key)?.takeIf { state.account == account }
                    if (current == null) {
                        notify("Open PR #${snapshot.pr.number} to review its comments",
                            "Your drafts are saved for ${repo.slug} #${snapshot.pr.number}. Open that PR from Pull Requests first.", NotificationType.INFORMATION)
                    } else {
                        val file = firstAiCommentFile(current, drafts())
                        if (file != null) openDiff(file, focus = true)
                        else notify("No AI comments in the current diff",
                            "The comments may have been removed or their locations may need rechecking after a new push.", NotificationType.INFORMATION)
                    }
                })
        }
    }

    fun fix(thread: ReviewThread) {
        val repo = state.repository ?: return; val snapshot = state.snapshot ?: return
        if (state.busy || state.offline) return
        val current = snapshot.threads.firstOrNull { it.id == thread.id } ?: return
        if (demo) { message("Demo: Fix opens an interactive AI CLI terminal in your real checkout. Local changes are reviewed in Rider's Changes view."); return }
        saveWorkspaceDocuments()
        val terminalProvider = dev.prostacked.settings.ProStackedToolSettings.get().state.provider
        task("Opening AI fix terminal", { token ->
            change { it.copy(fixingThread = current.id) }
            feedbackAi(repo).prepareTerminalFix(snapshot, current, token)
        }) { command ->
            if (state.repository != repo || state.snapshot?.pr?.number != snapshot.pr.number || state.branch != snapshot.pr.head) {
                message("The active PR changed before the terminal opened. Open the PR and retry Fix."); return@task
            }
            AiFixTerminal.open(project, command) { detail -> notifyAiError(terminalProvider, detail) }
            val status = "AI terminal opened. Follow progress and continue there; inspect local edits in Rider's Changes view."
            change { it.copy(feedbackFixStatus = it.feedbackFixStatus + (current.id to status), message = status) }
        }
    }
    fun dismissAssessment(threadId: String) { change { it.copy(assessments = it.assessments - threadId) } }
    override fun dispose() { cancelBackgroundRefresh(); cancellation.cancel(); scope.cancel(); listeners.clear(); editorFiles.clear() }
    companion object { fun get(project: Project) = project.getService(WorkspaceService::class.java) }
}
