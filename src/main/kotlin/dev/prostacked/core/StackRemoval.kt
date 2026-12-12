package dev.prostacked.core

import com.google.gson.JsonParser
import java.nio.file.Path
import java.time.Duration

data class StackRemovalPull(val branch: String, val number: Int, val headSha: String)
data class StackRemovalPreview(val stack: PrStack, val currentBranch: String, val localHeads: Map<String, String>,
                               val remoteHeads: Map<String, String>, val openPulls: List<StackRemovalPull>)
data class StackRemovalOptions(val github: Boolean = true, val closePulls: Boolean = false, val comment: String = "",
                               val deleteRemote: Boolean = false, val deleteLocal: Boolean = false)
data class StackRemovalResult(val unstacked: Boolean, val completed: List<String>, val error: String? = null, val cancelled: Boolean = false)

fun stackRemovalCommands(repo: Repository, preview: StackRemovalPreview, options: StackRemovalOptions): List<List<String>> = buildList {
    add(listOf("gh", "stack", "unstack") + if (options.github) emptyList() else listOf("--local"))
    if (options.closePulls) preview.openPulls.asReversed().forEach { pr ->
        add(listOf("gh", "pr", "close", pr.number.toString(), "--repo", repo.slug) +
            if (options.comment.isBlank()) emptyList() else listOf("--comment", options.comment.trim()))
    }
    if (options.deleteRemote && preview.remoteHeads.isNotEmpty()) add(listOf("git", "push", "--atomic") +
        preview.remoteHeads.map { (branch, sha) -> "--force-with-lease=refs/heads/$branch:$sha" } + repo.remote +
        preview.remoteHeads.keys.map { ":refs/heads/$it" })
    if (options.deleteLocal && preview.localHeads.isNotEmpty()) {
        if (preview.currentBranch in preview.localHeads) add(listOf("git", "switch", "--", preview.stack.base))
        add(listOf("git", "branch", "-D", "--") + preview.localHeads.keys)
    }
}

/** Optional deletion is explicit, limited to the displayed layers, and guarded against intervening updates. */
class StackRemoval(private val repo: Repository, private val delegate: ProcessRunner) {
    private fun runner(token: Cancellation) = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                         timeout: Duration, onLine: (String) -> Unit) = delegate.run(root, arguments, input, token, timeout, onLine)
    }
    private fun verifyStack(stack: PrStack, runner: ProcessRunner) {
        require(stack.layers.isNotEmpty() && stack.layers.map { it.branch }.distinct().size == stack.layers.size && stack.layers.none { it.branch == stack.base }) {
            "The stack's branch list is invalid. Refresh before unstacking."
        }
        val actual = JsonParser.parseString(runner.run(repo.root, listOf("gh", "stack", "view", "--json")).checked("Read local stack")).asJsonObject
        require(actual.str("trunk") == stack.base && actual.items("branches").map { it.str("name") } == stack.layers.map { it.branch }) {
            "The local stack changed. Refresh and reopen Unstack."
        }
        stack.layers.forEach { layer ->
            require(layer.branch.isNotBlank() && !layer.branch.startsWith('-')) { "Invalid stack branch." }
            if (layer.pr != null) require(actual.items("branches").first { it.str("name") == layer.branch }.child("pr").int("number") == layer.pr) {
                "The PR linked to ${layer.branch} changed. Refresh before unstacking."
            }
        }
    }
    private fun localHeads(git: GitWorkspace, stack: PrStack): Map<String, String> {
        val wanted = stack.layers.map { it.branch }.toSet()
        return git.raw("for-each-ref", "--format=%(refname:short)%09%(objectname)", "refs/heads").lineSequence()
            .map { it.split('\t') }.filter { it.size == 2 && it[0] in wanted }.associate { it[0] to it[1] }
    }
    fun prepare(stack: PrStack, token: Cancellation): StackRemovalPreview {
        val runner = runner(token); val git = GitWorkspace(repo.root, runner); val api = GitHubGateway(repo.root, runner)
        verifyStack(stack, runner)
        val refs = stack.layers.map { "refs/heads/${it.branch}" }
        val remote = runner.run(repo.root, listOf("git", "ls-remote", "--heads", repo.remote) + refs).checked("Read remote stack branches")
            .lineSequence().map { it.split('\t') }.filter { it.size == 2 && it[1] in refs }.associate { it[1].removePrefix("refs/heads/") to it[0] }
        val pulls = stack.layers.mapNotNull { layer -> layer.pr?.let { number ->
            val pr = api.api("repos/${repo.slug}/pulls/$number").obj()
            check(pr.child("head").str("ref") == layer.branch && pr.child("head").child("repo").str("full_name").equals(repo.slug, true)) { "PR #$number belongs to a different source branch." }
            if (pr.str("state") == "open") StackRemovalPull(layer.branch, number, pr.child("head").str("sha")) else null
        } }
        token.check()
        return StackRemovalPreview(stack, git.branch(), localHeads(git, stack), remote, pulls)
    }
    fun execute(preview: StackRemovalPreview, options: StackRemovalOptions, token: Cancellation,
                progress: (String) -> Unit = {}): StackRemovalResult {
        val runner = runner(token); val git = GitWorkspace(repo.root, runner); val api = GitHubGateway(repo.root, runner)
        val completed = mutableListOf<String>(); var unstacked = false
        return git.exclusive {
            try {
                token.check(); verifyStack(preview.stack, runner)
                val layerNames = preview.stack.layers.map { it.branch }.toSet()
                require(layerNames.containsAll(preview.localHeads.keys) && layerNames.containsAll(preview.remoteHeads.keys)) { "Deletion targets must belong to this stack." }
                require(git.branch() == preview.currentBranch && git.branch() in preview.stack.layers.map { it.branch }) {
                    "Checkout changed. Check out a stack layer and reopen Unstack."
                }
                if (options.deleteLocal) {
                    git.ensureClean()
                    require(localHeads(git, preview.stack) == preview.localHeads) { "Local branches changed. Reopen Unstack before deleting them." }
                    if (preview.currentBranch in preview.localHeads) git.git("rev-parse", "--verify", "refs/heads/${preview.stack.base}")
                }
                if (options.closePulls) preview.openPulls.forEach { expected ->
                    val pr = api.api("repos/${repo.slug}/pulls/${expected.number}").obj()
                    require(pr.str("state") == "open" && pr.child("head").str("ref") == expected.branch &&
                        pr.child("head").child("repo").str("full_name").equals(repo.slug, true) && pr.child("head").str("sha") == expected.headSha) {
                        "PR #${expected.number} changed. Reopen Unstack before closing it."
                    }
                }
                stackRemovalCommands(repo, preview, options).forEachIndexed { index, command ->
                    token.check()
                    // Recheck immediately before local deletion, including when a prior network operation was slow.
                    if (command.take(2) == listOf("git", "switch"))
                        require(git.branch() == preview.currentBranch) { "Checkout changed; branch deletion was stopped." }
                    if (command.take(3) == listOf("git", "branch", "-D")) {
                        val expected = if (preview.currentBranch in preview.localHeads) preview.stack.base else preview.currentBranch
                        require(git.branch() == expected && localHeads(git, preview.stack) == preview.localHeads) { "Local branches or checkout changed; deletion was stopped." }
                    }
                    progress(displayStackCommand(command))
                    runner.run(repo.root, command, timeout = Duration.ofMinutes(5), onLine = progress).checkedStackOutput("${command.take(3).joinToString(" ")}")
                    completed.add(displayStackCommand(command))
                    if (index == 0) unstacked = true
                }
                StackRemovalResult(unstacked, completed)
            } catch (error: Exception) {
                StackRemovalResult(unstacked, completed,
                    "${error.message ?: "Unstack stopped."}\n${if (completed.isEmpty()) "No actions confirmed complete." else "Confirmed ${completed.size} action(s) complete."} The interrupted action may have made partial changes; refresh before retrying. Remaining actions were not run.",
                    error is java.util.concurrent.CancellationException)
            }
        }
    }
}
