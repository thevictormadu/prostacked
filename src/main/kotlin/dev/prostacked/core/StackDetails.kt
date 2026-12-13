package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** Layers are stored bottom-to-top; the UI displays the reverse with the base at the bottom. */
data class StackLayerDetails(val layer: StackLayer, val draft: Boolean? = null, val additions: Int? = null,
    val deletions: Int? = null, val checks: String = "", val needsRebase: Boolean? = null, val counts: StackLayerCounts? = null)
data class StackDetails(val stack: PrStack, val layers: List<StackLayerDetails>, val branch: String,
    val rebaseInProgress: Boolean = false, val warning: String? = null, val pausedBranch: String? = null)

enum class StackRebaseMode(val label: String, val flag: String?, val description: String) {
    WHOLE("Rebase whole stack", null, "Fetch the base and rebase every layer from the base to the top."),
    UPSTACK("Rebase upstack", "--upstack", "Rebase from the selected layer to the top of the stack."),
    DOWNSTACK("Rebase downstack", "--downstack", "Rebase from the base through the selected layer."),
    LAYERS("Rebase layers onto each other", "--no-trunk", "Rebase layers onto their parents without fetching or rebasing onto the base.")
}

fun affectedStackLayers(stack: PrStack, mode: StackRebaseMode, selected: String?): List<String> {
    val branches = stack.layers.map { it.branch }
    return when (mode) {
        StackRebaseMode.UPSTACK -> branches.drop(branches.indexOf(selected).also { require(it >= 0) })
        StackRebaseMode.DOWNSTACK -> branches.take(branches.indexOf(selected).also { require(it >= 0) } + 1)
        else -> branches
    }
}

fun stackOperationArguments(action: String, remote: String, mode: StackRebaseMode = StackRebaseMode.WHOLE): List<String> = when (action) {
    "rebase" -> listOf("rebase", "--remote", remote) + listOfNotNull(mode.flag)
    "push" -> listOf("push", "--remote", remote)
    "sync" -> listOf("sync", "--remote", remote)
    "continue" -> listOf("rebase", "--continue")
    "abort" -> listOf("rebase", "--abort")
    "unstack" -> listOf("unstack")
    "unstack-local" -> listOf("unstack", "--local")
    else -> error("Unknown stack action: $action")
}

fun validateStackPlan(git: GitWorkspace, base: String, branches: List<String>, allowStaleTrunk: Boolean = true) {
    require(branches.isNotEmpty() && branches.distinct().size == branches.size) { "Add distinct branches in dependency order." }
    require(base !in branches) { "The base cannot also be a stack layer." }
    (branches + base).forEach { name ->
        require(name.isNotBlank() && !name.startsWith('-') && name != "HEAD") { "Choose a valid branch name." }
        git.git("check-ref-format", "refs/heads/$name")
    }
    val existing = git.branches().toSet()
    require(base in existing) { "Select an existing local base branch." }
    var parent = base
    branches.forEachIndexed { index, branch ->
        if (branch in existing) {
            val result = git.runner.run(git.root, listOf("git", "merge-base", "--is-ancestor", "refs/heads/$parent", "refs/heads/$branch"))
            val staleTrunk = allowStaleTrunk && index == 0 && result.code == 1 &&
                git.runner.run(git.root, listOf("git", "merge-base", "refs/heads/$base", "refs/heads/$branch")).code == 0
            require(result.code == 0 || staleTrunk) {
                "$branch does not descend from $parent. Reorder or rebase the existing branches first."
            }
            parent = branch
        } // A new branch starts at its parent's tip, so the next existing branch must descend from that same tip.
    }
}

class StackDetailsLoader(private val repo: Repository, delegate: ProcessRunner, private val token: Cancellation) {
    private val runner = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                         timeout: Duration, onLine: (String) -> Unit) = delegate.run(root, arguments, input, token, timeout, onLine)
    }
    private val git = GitWorkspace(repo.root, runner)
    fun load(stack: PrStack): StackDetails {
        val local = git.branches().toSet()
        val current = runCatching { git.branch() }.getOrDefault("Detached HEAD")
        val numbers = stack.layers.mapNotNull { it.pr }.distinct()
        val response = runCatching {
            if (numbers.isEmpty()) objectOf() else {
                val fields = numbers.joinToString(" ") { "pr$it:pullRequest(number:$it){title state isDraft additions deletions changedFiles commits(last:1){totalCount nodes{commit{statusCheckRollup{state}}}}}" }
                GitHubGateway(repo.root, runner).graphql("query(\$owner:String!,\$name:String!){repository(owner:\$owner,name:\$name){$fields}}",
                    objectOf("owner" to repo.owner, "name" to repo.name)).child("repository")
            }
        }
        token.check()
        val layers = stack.layers.mapIndexed { index, layer ->
            val pr = layer.pr?.let { response.getOrNull()?.child("pr$it") }?.takeIf { it.has("state") }
            val parent = if (index == 0) stack.base else stack.layers[index - 1].branch
            val needsRebase = if (layer.branch !in local || parent !in local || layer.state == "merged") null else {
                val localCheck = runner.run(repo.root, listOf("git", "merge-base", "--is-ancestor", "refs/heads/$parent", "refs/heads/${layer.branch}"))
                if (localCheck.code !in 0..1) null else {
                    val remoteBase = "refs/remotes/${repo.remote}/${stack.base}"
                    val remoteBehind = index == 0 && runner.run(repo.root, listOf("git", "show-ref", "--verify", "--quiet", remoteBase)).code == 0 &&
                        runner.run(repo.root, listOf("git", "merge-base", "--is-ancestor", remoteBase, "refs/heads/${layer.branch}")).code == 1
                    localCheck.code == 1 || remoteBehind
                }
            }
            val stats = if (pr != null) pr.int("additions") to pr.int("deletions") else if (layer.branch in local && parent in local) {
                runCatching { git.raw("diff", "--numstat", "refs/heads/$parent...refs/heads/${layer.branch}").lineSequence()
                    .map { it.split('\t') }.filter { it.size >= 3 }.fold(0 to 0) { sum, row -> (sum.first + (row[0].toIntOrNull() ?: 0)) to (sum.second + (row[1].toIntOrNull() ?: 0)) } }.getOrNull()
            } else null
            val localCounts = if (layer.branch in local && parent in local) runCatching {
                git.layerCounts("refs/heads/$parent", "refs/heads/${layer.branch}", token)
            }.getOrNull() else null
            val counts = localCounts ?: if (pr != null && pr.has("changedFiles") && pr.child("commits").has("totalCount"))
                StackLayerCounts(pr.int("changedFiles"), pr.child("commits").int("totalCount")) else null
            StackLayerDetails(layer.copy(title = pr?.str("title") ?: layer.title, state = pr?.str("state")?.lowercase() ?: layer.state),
                pr?.bool("isDraft"), stats?.first, stats?.second,
                pr?.child("commits")?.items("nodes")?.firstOrNull()?.child("commit")?.child("statusCheckRollup")?.str("state").orEmpty(), needsRebase, counts)
        }
        token.check()
        val recovery = stackRebaseBranch(git, stack)
        return StackDetails(stack, layers, current, recovery != null,
            response.exceptionOrNull()?.let { "PR status could not be refreshed: ${it.message}" }, recovery)
    }
}

fun sameStack(first: PrStack, second: PrStack): Boolean =
    if (first.number != null && second.number != null) first.number == second.number
    else first.base == second.base && first.layers.any { layer -> second.layers.any { it.branch == layer.branch } }

/** Recovery controls must never operate on a different stack's paused rebase. */
fun stackRebaseInProgress(git: GitWorkspace, stack: PrStack): Boolean = stackRebaseBranch(git, stack) != null

private fun stackRebaseBranch(git: GitWorkspace, stack: PrStack): String? = runCatching {
    val path = git.commonDir().resolve("gh-stack-rebase-state")
    if (!Files.isRegularFile(path)) return null
    val state = com.google.gson.JsonParser.parseString(Files.readString(path)).asJsonObject
    val original = state.str("originalBranch")
    val layers = stack.layers.map { it.branch }
    if (original !in layers || state.str("stackTrunk").let { it.isNotBlank() && it != stack.base }) return null
    val gitDir = git.root.resolve(git.git("rev-parse", "--git-dir"))
    val rebasing = listOf("rebase-merge", "rebase-apply").map { gitDir.resolve("$it/head-name") }
        .firstOrNull(Files::isRegularFile)?.let { Files.readString(it).trim().removePrefix("refs/heads/") }
    if (rebasing != null) return rebasing.takeIf { it in layers }
    // A common journal can also be visible from another linked working tree.
    val multipleWorktrees = git.git("worktree", "list", "--porcelain").lineSequence().count { it.startsWith("worktree ") } > 1
    if (multipleWorktrees && runCatching { git.branch() }.getOrNull() != original) null else original
}.getOrNull()
