package dev.prostacked.core

import com.google.gson.JsonParser
import java.time.Duration

enum class StackTracking { TRACKED, MISSING, DIFFERENT, UNKNOWN }

/** [stack] holds the layers that are really in place. [error] is set when adding stopped early. */
data class StackAddResult(val stack: PrStack, val added: List<String>, val remaining: List<String> = emptyList(),
                          val output: String = "", val error: Throwable? = null)

class StackGateway(private val repo: Repository, private val runner: ProcessRunner, private val github: GitHubGateway) {
    private val git = GitWorkspace(repo.root, runner)
    fun available(): Boolean = runCatching { runner.run(repo.root, listOf("gh", "stack", "--help")).code == 0 }.getOrDefault(false)
    fun remote(): List<PrStack> = github.pages("repos/${repo.slug}/stacks").map { o ->
        PrStack(o.int("number"), o.child("base").str("ref"), o.items("pull_requests").map { p ->
            StackLayer(p.child("head").str("ref"), p.int("number"), if (p.str("merged_at").isNotBlank()) "merged" else p.str("state"), p.str("title"))
        })
    }
    private val view = listOf("gh", "stack", "view", "--json")
    fun current(): String = runner.run(repo.root, view).checked("Read local stack")

    private fun matches(stack: PrStack, output: String): Boolean {
        val actual = JsonParser.parseString(output).asJsonObject
        return actual.str("trunk") == stack.base && actual.items("branches").map { it.str("name") } == stack.layers.map { it.branch }
    }

    // A plain Git checkout can put us on a published branch without registering its stack.
    internal fun tracking(stack: PrStack): StackTracking {
        val result = runner.run(repo.root, view)
        return when {
            result.code == 0 -> if (matches(stack, result.stdout)) StackTracking.TRACKED else StackTracking.DIFFERENT
            result.code == 2 && (result.stderr + result.stdout).contains("not part of a stack", ignoreCase = true) -> StackTracking.MISSING
            else -> error(result.stderr.ifBlank { result.stdout }.trim().ifBlank { "gh stack view exited with ${result.code}" })
        }
    }

    fun checkoutStack(stack: PrStack, expectedBranch: String, token: Cancellation, progress: (String) -> Unit): Unit = git.exclusive {
        val number = requireNotNull(stack.number)
        require(!stack.locallyModified && git.branch() == expectedBranch && stack.layers.any { it.branch == expectedBranch }) {
            "The checkout or stack changed. Refresh before checking out this stack."
        }
        git.ensureClean()
        check(!stackRebaseInProgress(git, stack)) { "Finish the paused rebase before checking out a stack." }
        check(tracking(stack) == StackTracking.MISSING) { "Local tracking changed. Refresh the stack." }
        token.check()
        val command = listOf("gh", "stack", "checkout", number.toString())
        progress(displayStackCommand(command))
        runner.run(repo.root, command, cancellation = token, onLine = progress).checkedStackOutput("Check out stack #$number")
        requireCurrent(stack)
    }
    fun create(base: String, branches: List<String>, cancel: Cancellation, progress: (String) -> Unit = {}): String = git.exclusive {
        git.ensureClean(); validateTracked(base, branches); cancel.check()
        val current = git.branch()
        val otherCheckouts = git.worktrees().filterNot { sameWorktreePath(it.path, repo.root) }
        otherCheckouts.firstOrNull { it.branch in branches }?.let {
            error("${it.branch} is checked out in another worktree at ${it.path}. Free that layer before creating the stack.")
        }
        // gh stack init rejects a detached HEAD or a checkout belonging to another stack.
        // It can adopt the first layer directly while --base names the occupied trunk.
        if (otherCheckouts.any { it.branch == base }) {
            val first = branches.first()
            if (current != first) {
                if (first in git.branches()) git.git("switch", "--", first)
                else git.git("switch", "--no-track", "-c", first, "refs/heads/$base")
            }
        } else if (current != base) git.git("switch", "--", base)
        val command = listOf("gh", "stack", "init", "--base", base) + branches
        progress(displayStackCommand(command))
        runner.run(repo.root, command, cancellation = cancel, onLine = progress).checkedStackOutput("Create local stack")
    }
    /** Remote-only picks become local branches tracking the remote first; they are removed again if the plan is rejected. */
    private fun validateTracked(base: String, branches: List<String>, allowStaleTrunk: Boolean = true) {
        val created = git.trackRemoteBranches(listOf(base) + branches, repo.remote)
        try { validateStackPlan(git, base, branches, allowStaleTrunk) }
        catch (e: Exception) { created.forEach { runCatching { git.git("branch", "-D", it) } }; throw e }
    }
    fun checkout(layer: StackLayer, cancel: Cancellation): String = git.exclusive {
        git.ensureClean()
        runner.run(repo.root, listOf("gh", "stack", "checkout", layer.branch), cancellation = cancel).checked("Checkout stack layer")
    }
    /**
     * Adds [branches] bottom to top; `gh stack add` accepts one at a time and checks out each new top.
     * The whole plan is validated first. Layers added before a later step fails stay in the stack and are reported in the result.
     */
    fun addLayers(stack: PrStack, branches: List<String>, cancel: Cancellation, progress: (String) -> Unit = {}): StackAddResult = git.exclusive {
        git.ensureClean()
        val existing = stack.layers.map { it.branch } + stack.base
        branches.firstOrNull { it in existing }?.let { throw IllegalArgumentException("$it is already in the stack.") }
        val top = requireNotNull(stack.layers.lastOrNull()).branch
        validateTracked(top, branches, allowStaleTrunk = false); cancel.check()
        git.git("switch", "--", top)
        var grown = stack
        val output = mutableListOf<String>()
        branches.forEachIndexed { index, branch ->
            val next = grown.copy(layers = grown.layers + StackLayer(branch, null))
            try {
                cancel.check()
                requireCurrent(grown)
                val command = listOf("gh", "stack", "add", branch)
                progress(displayStackCommand(command))
                output += runner.run(repo.root, command, cancellation = cancel, onLine = progress).checkedStackOutput("Add stack layer")
                grown = next
            } catch (e: Exception) {
                // The CLI can record the layer before it reports a failure or is cancelled.
                val recorded = runCatching { matches(next, current()) }.getOrDefault(false)
                if (index == 0 && !recorded) throw e
                val added = branches.take(if (recorded) index + 1 else index)
                return@exclusive StackAddResult(if (recorded) next else grown, added, branches.drop(added.size), output.joinToString("\n"), e)
            }
        }
        StackAddResult(grown, branches, output = output.joinToString("\n"))
    }
    fun validateModify(stack: PrStack) { git.ensureClean(); requireCurrent(stack) }
    private fun requireCurrent(stack: PrStack) {
        require(matches(stack, current())) {
            "The CLI's local stack differs from this view. Check out a layer and refresh the stack before continuing."
        }
    }
    internal fun prunePreview(stack: PrStack, token: Cancellation): StackPrunePreview {
        token.check()
        val output = current()
        require(matches(stack, output)) { "Local stack changed. Refresh before pruning." }
        return stackPrunePreview(stack, JsonParser.parseString(output).asJsonObject, repo, git, github, token)
    }

    fun operation(action: String, cancel: Cancellation, progress: (String) -> Unit = {},
                  stack: PrStack? = null, mode: StackRebaseMode = StackRebaseMode.WHOLE, fromBranch: String? = null,
                  expectedCheckout: String? = null, prune: StackPrunePreview? = null): String = git.exclusive {
        if (expectedCheckout != null) require(runCatching { git.branch() }.getOrDefault("Detached HEAD") == expectedCheckout) {
            "The checkout changed after preview. Refresh and reopen the operation."
        }
        val args = stackOperationArguments(action, repo.remote, mode, prune != null)
        if (stack != null && action in setOf("continue", "abort"))
            require(stackRebaseInProgress(git, stack)) { "There is no paused rebase belonging to this stack. Refresh before continuing." }
        if (stack != null && action !in setOf("continue", "abort")) {
            require(git.branch() in stack.layers.map { it.branch }) { "Check out a layer of this stack first." }
            requireCurrent(stack)
        }
        if (action !in setOf("continue", "abort")) git.ensureClean()
        cancel.check()
        if (fromBranch != null && action == "rebase" && mode in setOf(StackRebaseMode.UPSTACK, StackRebaseMode.DOWNSTACK)) {
            require(stack != null && fromBranch in stack.layers.map { it.branch }) { "Select a stack layer." }
            git.git("switch", "--", fromBranch)
        }
        if (prune != null) {
            require(stack != null && prune.allowed && prunePreview(stack, cancel) == prune) {
                "Pruning targets changed. Review the branches again before syncing."
            }
        }
        cancel.check()
        val command = listOf("gh", "stack") + args
        progress(displayStackCommand(command))
        runner.run(repo.root, command, cancellation = cancel,
            timeout = Duration.ofMinutes(15), onLine = progress).checkedStackOutput("Stack $action")
    }
    fun link(prs: List<Int>): PrStack {
        val o = github.api("repos/${repo.slug}/stacks", "POST", objectOf("pull_requests" to prs)).obj()
        return PrStack(o.int("number"), o.child("base").str("ref"), o.items("pull_requests").map {
            StackLayer(it.child("head").str("ref"), it.int("number"), it.str("state"), it.str("title"))
        })
    }
    /** Adds a newly created layer PR to its stack on GitHub. The PR already exists, so a failure is a warning. */
    fun linkLayer(target: LayerPullRequest, created: Int, cancel: Cancellation): String? {
        val command = stackLinkCommand(target, created) ?: return null
        return runCatching { runner.run(repo.root, command, cancellation = cancel).checkedStackOutput("Add PR #$created to the stack") }
            .exceptionOrNull()?.let { "PR created, but it was not added to the stack on GitHub. Push stack will add it. ${it.message.orEmpty()}".trim() }
    }
    fun mergeThrough(stack: PrStack, through: Int, cancel: Cancellation, method: String = "squash", progress: (String) -> Unit = {}): String = git.exclusive {
        require(!stack.locallyModified) { "Push the modified stack before merging it." }
        require(stack.layers.any { it.pr == through })
        stack.layers.takeWhile { it.pr != through }.plus(stack.layers.first { it.pr == through })
            .filter { it.state != "merged" }.forEach { layer ->
                val number = requireNotNull(layer.pr) { "Publish every stack layer before merging." }
                val current = github.pull(repo, number)
                if (current.state != "merged") current.mergeBlockedReason()?.let { error("Cannot merge PR #$number: $it") }
            }
        // Use GitHub's stack-aware merge, never iterate individual force merges.
        val command = listOf("gh", "stack", "merge", through.toString(), "--merge-method", method, "--yes")
        progress(displayStackCommand(command))
        runner.run(repo.root, command, cancellation = cancel,
            timeout = Duration.ofMinutes(5), onLine = progress).checkedStackOutput("Merge stack through PR #$through")
    }
}
