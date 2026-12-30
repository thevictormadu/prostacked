package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/** Layers are stored bottom-to-top; the UI displays the reverse with the base at the bottom. */
data class StackLayerDetails(val layer: StackLayer, val draft: Boolean? = null, val additions: Int? = null,
    val deletions: Int? = null, val checks: String = "", val needsRebase: Boolean? = null, val counts: StackLayerCounts? = null,
    val mergeState: String = "", val reviewDecision: String = "", val repairReason: String? = null,
    val onlyOptionalCheckIssues: Boolean = false, val effectiveBase: String? = null,
    val publishedBase: String? = null,
    /** GitHub still reports conflicts, but the fixed branch only needs pushing. */
    val resolvedLocally: Boolean = false,
    /** GitHub rewrote or extended this branch, usually after a layer below it merged. */
    val newerOnGitHub: Boolean = false) {
    val hasConflicts get() = layer.pr != null && layer.state == "open" && mergeState.isConflict()
}
data class StackDetails(val stack: PrStack, val layers: List<StackLayerDetails>, val branch: String,
    val rebaseInProgress: Boolean = false, val warning: String? = null, val pausedBranch: String? = null,
    val tracking: StackTracking = StackTracking.UNKNOWN) {
    val needsRepair get() = layers.any { it.repairReason != null }
    /** The lowest conflict that still needs work; ones already resolved locally only need a push. */
    val unresolvedConflict get() = layers.firstOrNull { it.hasConflicts && !it.resolvedLocally }
    val newerOnGitHub get() = layers.filter { it.newerOnGitHub }
    val conflictsNeedPush get() = unresolvedConflict == null && layers.any { it.hasConflicts }
}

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

fun stackOperationArguments(action: String, remote: String, mode: StackRebaseMode = StackRebaseMode.WHOLE,
                            prune: Boolean = false): List<String> = when {
    prune && action != "sync" -> error("Only Sync can prune branches")
    action == "rebase" -> listOf("rebase", "--remote", remote) + listOfNotNull(mode.flag)
    action == "push" -> listOf("push", "--remote", remote)
    action == "sync" -> listOf("sync", "--remote", remote) + if (prune) listOf("--prune") else emptyList()
    action == "continue" -> listOf("rebase", "--continue")
    action == "abort" -> listOf("rebase", "--abort")
    action == "unstack" -> listOf("unstack")
    action == "unstack-local" -> listOf("unstack", "--local")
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
        val api = GitHubGateway(repo.root, runner)
        val response = runCatching {
            if (numbers.isEmpty()) objectOf() else {
                val fields = numbers.joinToString(" ") { "pr$it:pullRequest(number:$it){title state isDraft baseRefName headRefOid mergeable mergeStateStatus reviewDecision additions deletions changedFiles commits(last:1){totalCount nodes{commit{statusCheckRollup{state}}}}}" }
                api.graphql("query(\$owner:String!,\$name:String!){repository(owner:\$owner,name:\$name){$fields}}",
                    objectOf("owner" to repo.owner, "name" to repo.name)).child("repository")
            }
        }
        token.check()
        val optional = response.getOrNull()?.let { result ->
            api.optionalCheckIssues(repo, numbers.associateWith { result.child("pr$it") })
        }.orEmpty()
        var previousActive = stack.base
        val layers = stack.layers.map { layer ->
            val pr = layer.pr?.let { response.getOrNull()?.child("pr$it") }?.takeIf { it.has("state") }
            val state = pr?.str("state")?.lowercase() ?: layer.state
            val merged = state.equals("merged", true)
            // A squash merge leaves the old head outside the retargeted PR's history.
            // Unpublished stack edits still follow the local dependency order.
            val parent = pr?.str("baseRefName")?.takeIf { it.isNotBlank() && !stack.locallyModified } ?: previousActive
            if (!merged) previousActive = layer.branch
            val needsRebase = if (merged || layer.branch !in local) null else {
                val bases = buildList {
                    if (parent in local) add("refs/heads/$parent")
                    if (parent == stack.base) add("refs/remotes/${repo.remote}/$parent")
                }
                val checks = bases.map { ref ->
                    runner.run(repo.root, listOf("git", "merge-base", "--is-ancestor", ref, "refs/heads/${layer.branch}")).code
                }
                when {
                    1 in checks -> true
                    0 in checks -> false
                    else -> null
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
            StackLayerDetails(layer.copy(title = pr?.str("title") ?: layer.title, state = state),
                pr?.bool("isDraft"), stats?.first, stats?.second,
                pr?.rollup()?.str("state").orEmpty(), needsRebase, counts,
                pr?.githubMergeState().orEmpty(), pr?.str("reviewDecision").orEmpty(), onlyOptionalCheckIssues = layer.pr in optional, effectiveBase = parent,
                publishedBase = pr?.str("baseRefName")?.takeIf { it.isNotBlank() })
        }
        token.check()
        val recovery = stackRebaseBranch(git, stack)
        val checked = if (recovery != null || layers.none { it.layer.branch in local }) layers
            else markNewerOnGitHub(stack, markResolvedConflicts(checkHistory(stack, layers, local), response.getOrNull()), local, response.getOrNull())
        val tracking = runCatching {
            if (recovery == null && stack.layers.any { it.branch == current }) StackGateway(repo, runner, api).tracking(stack)
            else StackTracking.UNKNOWN
        }
        token.check()
        val warning = tracking.exceptionOrNull()?.let { "Could not verify local stack tracking: ${it.message}" }
            ?: response.exceptionOrNull()?.let { "PR status could not be refreshed: ${it.message}" }
        return StackDetails(stack, checked, current, recovery != null, warning, recovery, tracking.getOrDefault(StackTracking.UNKNOWN))
    }

    /**
     * GitHub compares the published branches, so it keeps reporting a conflict until the rebased ones are pushed.
     * The local tip must hold commits GitHub lacks, on top of layers that are all in order.
     */
    private fun markResolvedConflicts(layers: List<StackLayerDetails>, response: com.google.gson.JsonObject?): List<StackLayerDetails> {
        val ordered = layers.takeWhile { it.layer.state.equals("merged", true) || (it.needsRebase == false && it.repairReason == null) }.size
        return layers.mapIndexed { index, row ->
            val published = row.layer.pr?.let { response?.child("pr$it")?.str("headRefOid") }.orEmpty()
            if (!row.hasConflicts || index >= ordered || published.isBlank()) return@mapIndexed row
            // Exit code 1 only: 0 means GitHub already has this tip, and an unknown commit means someone else pushed.
            val ahead = runner.run(repo.root, listOf("git", "merge-base", "--is-ancestor", "refs/heads/${row.layer.branch}", published)).code == 1
            row.copy(resolvedLocally = ahead)
        }
    }

    /** Comparing outdated copies with each other would suggest a rebase or repair that GitHub has already done. */
    private fun markNewerOnGitHub(stack: PrStack, layers: List<StackLayerDetails>, local: Set<String>, response: com.google.gson.JsonObject?): List<StackLayerDetails> {
        if (stack.locallyModified) return layers
        val history = PublishedHistory(git, repo.remote, stack.base)
        val newer = layers.filter { row ->
            token.check()
            val published = row.layer.pr?.let { response?.child("pr$it")?.str("headRefOid") }.orEmpty()
            row.layer.state == "open" && row.layer.branch in local && published.isNotBlank() &&
                history.newerOnGitHub(row.layer.branch, git.git("rev-parse", "refs/heads/${row.layer.branch}"), published)
        }.map { it.layer.branch }.toSet()
        return if (newer.isEmpty()) layers else layers.map {
            it.copy(newerOnGitHub = it.layer.branch in newer, needsRebase = null, repairReason = null, resolvedLocally = false)
        }
    }

    private fun checkHistory(stack: PrStack, layers: List<StackLayerDetails>, local: Set<String>): List<StackLayerDetails> {
        val active = stack.copy(layers = layers.map { it.layer })
        val recorded = recordedStackBases(git, active)
        val broken = brokenStackBases(git, active, local)
        val trunk = if (stack.base in local) "refs/heads/${stack.base}" else "refs/remotes/${repo.remote}/${stack.base}"
        return layers.mapIndexed { index, row ->
            val name = row.layer.branch
            val parent = layers.subList(0, index).lastOrNull { it.layer.branch == row.effectiveBase }?.layer
            val reason = when {
                row.layer.state.equals("merged", true) -> return@mapIndexed row.copy(needsRebase = null)
                // A plain git rebase leaves gh-stack's recorded base behind. The history itself is already right.
                row.needsRebase == false -> null
                parent == null || parent.state.equals("merged", true) || row.needsRebase == null ->
                    if (name in broken) "$name no longer contains its recorded base." else null
                independent(trunk, parent.branch, name, recorded[name].takeIf { name !in broken }) -> "$name does not build on ${parent.branch}."
                else -> null
            }
            if (reason == null) row else row.copy(needsRebase = false, repairReason = reason)
        }
    }

    // A parent that advanced or was rewritten still shares layer history with its child, so a rebase is enough.
    // Independent siblings share only commits already on the trunk.
    private fun independent(trunk: String, parent: String, child: String, recordedBase: String?): Boolean {
        val lower = "refs/heads/$parent"
        val fork = runner.run(repo.root, listOf("git", "merge-base", "--all", lower, "refs/heads/$child"))
        if (fork.code != 0 || fork.stdout.trim().lines().size != 1) return false
        fun onTrunk(ref: String) = runner.run(repo.root, listOf("git", "merge-base", "--is-ancestor", ref, trunk)).code
        if (onTrunk(fork.stdout.trim()) != 0 || onTrunk(lower) != 1) return false
        // After an amend, the child still contains the parent's earlier tip, known from gh-stack or the parent's reflog.
        val earlier = runner.run(repo.root, listOf("git", "merge-base", "--fork-point", lower, "refs/heads/$child"))
        return listOfNotNull(recordedBase, earlier.stdout.trim().takeIf { earlier.code == 0 && it.isNotBlank() }).none { onTrunk(it) == 1 }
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
