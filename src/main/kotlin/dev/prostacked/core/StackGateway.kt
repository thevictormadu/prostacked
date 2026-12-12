package dev.prostacked.core

import com.google.gson.JsonParser
import java.time.Duration

class StackGateway(private val repo: Repository, private val runner: ProcessRunner, private val github: GitHubGateway) {
    private val git = GitWorkspace(repo.root, runner)
    fun available(): Boolean = runCatching { runner.run(repo.root, listOf("gh", "stack", "--help")).code == 0 }.getOrDefault(false)
    fun remote(): List<PrStack> = github.pages("repos/${repo.slug}/stacks").map { o ->
        PrStack(o.int("number"), o.child("base").str("ref"), o.items("pull_requests").map { p ->
            StackLayer(p.child("head").str("ref"), p.int("number"), if (p.str("merged_at").isNotBlank()) "merged" else p.str("state"), p.str("title"))
        })
    }
    fun current(): String = runner.run(repo.root, listOf("gh", "stack", "view", "--json")).checked("Read local stack")
    fun create(base: String, branches: List<String>, cancel: Cancellation): String = git.exclusive {
        git.ensureClean(); git.validateStack(base, branches)
        runner.run(repo.root, listOf("gh", "stack", "init", "--base", base) + branches, cancellation = cancel).checked("Create local stack")
    }
    fun checkout(layer: StackLayer, cancel: Cancellation): String = git.exclusive {
        git.ensureClean()
        runner.run(repo.root, listOf("gh", "stack", "checkout", layer.branch), cancellation = cancel).checked("Checkout stack layer")
    }
    fun operation(action: String, cancel: Cancellation, progress: (String) -> Unit = {}): String = git.exclusive {
        val args = when (action) {
            "rebase" -> listOf("rebase")
            "push" -> listOf("push", "--remote", repo.remote)
            "sync" -> listOf("sync", "--remote", repo.remote)
            "continue" -> listOf("rebase", "--continue")
            "abort" -> listOf("rebase", "--abort")
            else -> error("Unknown stack action")
        }
        if (action !in setOf("continue", "abort")) git.ensureClean()
        val before = runCatching { current() }.getOrDefault("")
        val output = runner.run(repo.root, listOf("gh", "stack") + args, cancellation = cancel,
            timeout = Duration.ofMinutes(15), onLine = progress).checked("Stack $action")
        // Exit zero can mean a divergence was refused; show actual CLI output and refreshed state.
        output + "\n\n" + runCatching { current() }.getOrDefault(before)
    }
    fun link(prs: List<Int>): PrStack {
        val o = github.api("repos/${repo.slug}/stacks", "POST", objectOf("pull_requests" to prs)).obj()
        return PrStack(o.int("number"), o.child("base").str("ref"), o.items("pull_requests").map {
            StackLayer(it.child("head").str("ref"), it.int("number"), it.str("state"), it.str("title"))
        })
    }
    fun mergeThrough(stack: PrStack, through: Int, cancel: Cancellation, method: String = "squash"): String = git.exclusive {
        require(stack.layers.any { it.pr == through })
        stack.layers.takeWhile { it.pr != through }.plus(stack.layers.first { it.pr == through })
            .filter { it.state != "merged" }.forEach { layer ->
                val number = requireNotNull(layer.pr) { "Publish every stack layer before merging." }
                val current = github.pull(repo, number)
                if (current.state != "merged") current.mergeBlockedReason()?.let { error("Cannot merge PR #$number: $it") }
            }
        // Use GitHub's stack-aware merge, never iterate individual force merges.
        runner.run(repo.root, listOf("gh", "stack", "merge", through.toString(), "--merge-method", method, "--yes"), cancellation = cancel,
            timeout = Duration.ofMinutes(5)).checked("Merge stack through PR #$through")
    }
}
