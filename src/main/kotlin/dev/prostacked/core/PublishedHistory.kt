package dev.prostacked.core

import java.nio.file.Files

/**
 * Tells a branch GitHub rewrote apart from one rewritten here and not pushed yet.
 * Merging part of a stack makes GitHub rebase every layer above it. The remote-tracking reflog keeps each version this
 * clone has seen published, and the branch reflog keeps each commit the local branch has been on.
 */
internal class PublishedHistory(private val git: GitWorkspace, private val remote: String, base: String) {
    private val trunk = "refs/remotes/$remote/$base"
    private val seenTips = mutableMapOf<String, List<String>>()

    /** Every version of [branch] seen on the remote, newest first. */
    fun tips(branch: String): List<String> = seenTips.getOrPut(branch) { existing(commits("refs/remotes/$remote/$branch")) }

    fun exists(commit: String) = existing(listOf(commit)).isNotEmpty()

    /** True when [commit] is already contained in any of [others]. */
    fun contains(others: Collection<String>, commit: String): Boolean {
        if (others.isEmpty()) return false
        val result = git.runner.run(git.root, listOf("git", "rev-list", "--max-count=1", commit, "--not") + others)
        return result.code == 0 && result.stdout.isBlank()
    }

    fun onTrunk(commit: String) = contains(existing(listOf(trunk)), commit)

    /** The local branch was once on [commit] and has since moved on, so the difference was made here. */
    private fun leftBehind(branch: String, commit: String) = contains(existing(commits("refs/heads/$branch")), commit)

    /** The published version [local] was built on. Commits after it have never been pushed. Null when that is unclear. */
    fun builtOn(branch: String, local: String): String? {
        val tips = tips(branch)
        val base = tips.firstOrNull { contains(listOf(local), it) } ?: return null
        if (onTrunk(base)) return null
        // An amended commit still contains older published versions; treating it as new work would apply it twice.
        return base.takeIf { tips.takeWhile { tip -> tip != base }.none { leftBehind(branch, it) } }
    }

    /** GitHub has a version of [branch] that this clone's branch never had. */
    fun newerOnGitHub(branch: String, local: String, published: String): Boolean {
        if (local == published) return false
        val known = exists(published)
        if (known && (contains(listOf(local), published) || leftBehind(branch, published))) return false
        return contains(tips(branch) + if (known) listOf(published) else emptyList(), local) || builtOn(branch, local) != null
    }

    /** Local branches holding commits GitHub has never seen. */
    fun unpushed(branches: List<String>): List<String> {
        val local = git.branches().toSet()
        return branches.filter { it in local && tips(it).isNotEmpty() && !contains(tips(it), "refs/heads/$it") }
    }

    private fun commits(ref: String): List<String> {
        val current = git.runner.run(git.root, listOf("git", "rev-parse", "--verify", "--quiet", "$ref^{commit}")).stdout.trim()
        val log = git.commonDir().resolve("logs").resolve(ref)
        val lines = if (Files.isRegularFile(log)) runCatching { Files.readAllLines(log) }.getOrDefault(emptyList()) else emptyList()
        // Each line starts with the old and new commit. The first old value covers a branch whose earlier log is packed.
        return (listOf(current) + lines.takeLast(100).asReversed().flatMap { it.split(' ', limit = 3).take(2).asReversed() })
            .filter { it.matches(commitId) && it.any { digit -> digit != '0' } }.distinct()
    }

    /** Old versions may have been garbage collected. */
    private fun existing(names: List<String>): List<String> {
        if (names.isEmpty()) return emptyList()
        val found = git.runner.run(git.root, listOf("git", "cat-file", "--batch-check=%(objecttype)"), input = names.joinToString("\n", postfix = "\n"))
        if (found.code != 0) return emptyList()
        return names.zip(found.stdout.trim().lines()).filter { it.second == "commit" }.map { it.first }
    }

    private companion object { val commitId = Regex("[0-9a-f]{40}|[0-9a-f]{64}") }
}

/** GitHub's version of a branch can't be fast-forwarded to, e.g. because GitHub rebased it after a merge below. */
class RewrittenBranchException(val branch: String, val local: String, val published: String, val unpushed: Boolean) : IllegalStateException(
    if (unpushed) "$branch was rewritten on GitHub, and your copy has commits that were never pushed. Update the stack, or move those commits to another branch first."
    else "$branch was rewritten on GitHub, so your copy is out of date.")

/**
 * Bring local layers up to GitHub's versions. Unpushed commits are replayed on top, and a layer is replayed only when
 * GitHub's copy does not build on the layer below. Nothing is guessed: unexplained local commits block the plan.
 */
internal fun GitWorkspace.planUpdate(
    stack: PrStack, names: List<String>, rows: List<RestoreLayer>, trunk: String, recorded: Map<String, String>,
    otherBranches: Set<String>, catalog: String, checkout: String, remote: String, backup: String, token: Cancellation,
): StackRestorePlan {
    val history = PublishedHistory(this, remote, stack.base)
    val merged = stack.layers.dropLast(names.size).flatMap { history.tips(it.branch) }
    val heads = linkedMapOf(stack.base to trunk)
    val bases = linkedMapOf<String, String>()
    val sources = linkedMapOf<String, List<String>>()
    val rewritten = linkedSetOf<String>()
    val lower = mutableListOf<String>()
    var start = trunk
    /** The new tip of the layer below, or null when it will be a commit that doesn't exist yet. */
    var below: String? = null
    val result = rows.mapIndexed { index, row ->
        token.check()
        val name = row.name; val local = row.local; val target = row.remote
        fun blocked(reason: String) = row.copy(status = reason, blocked = true)
        val builtOn = if (local == target || !row.published) null else history.builtOn(name, local)
        val superseded = local == target || !row.published || history.contains(history.tips(name), local) ||
            git(*(listOf("rev-list", "--count", "--left-only", "--cherry-pick", "$local...$target", "--not") + merged + lower).toTypedArray()) == "0" ||
            matchesReplayedLayer(local, row.parent, target, token)
        lower += local
        val own = builtOn.takeIf { !superseded }
        heads[name] = target; sources[name] = listOf(name)
        val problem = when {
            "branch refs/heads/$name" in otherBranches -> "Checked out in another worktree"
            !superseded && own == null -> row.status.takeIf { "local-only" in it } ?: "Has local-only commits · inspect before updating"
            own != null && git("rev-list", "--merges", "$own..$local").isNotBlank() -> "Your unpushed work contains a merge commit · push or rebase it first"
            own != null && git("cherry", target, local, own).lineSequence().any { it.startsWith("-") } -> "Some unpushed commits are already on GitHub · inspect before updating"
            else -> null
        }
        val parent: String
        var replay = false
        if (index == 0) {
            // Being behind the trunk is a normal rebase, not part of this update.
            parent = if (ancestor(trunk, target)) trunk else recorded[name]?.takeIf { history.contains(listOf(target), it) } ?: git("merge-base", trunk, target)
            start = parent
        } else {
            val onParent = below?.let { ancestor(it, target) } == true
            replay = !onParent
            val parentName = names[index - 1]
            parent = if (onParent) below!! else (history.tips(parentName) + rows[index - 1].local + rows[index - 1].remote + listOfNotNull(recorded[name]))
                .distinct().filter { history.contains(listOf(target), it) && !history.onTrunk(it) }
                .minByOrNull { git("rev-list", "--count", "$it..$target").toInt() } ?: ""
        }
        if (parent.isBlank()) { below = null; return@mapIndexed blocked(problem ?: "Doesn't build on ${names[index - 1]} · inspect before updating") }
        if (problem != null) { below = null; return@mapIndexed blocked(problem) }
        if (replay && git("rev-list", "--merges", "$parent..$target").isNotBlank()) { below = null; return@mapIndexed blocked("Contains merge commits · rebase it first") }
        bases[name] = parent
        if (own != null) {
            // Branch names can't contain a space, so this never collides with a real layer.
            val extra = "$name unpushed"
            heads[extra] = local; bases[extra] = own; sources[name] = listOf(name, extra)
        }
        if (replay || own != null) rewritten += name
        below = when { replay -> null; own == null -> target; own == target -> local; else -> null }
        val count = own?.let { git("rev-list", "--count", "$it..$local").toInt() } ?: 0
        val kept = "$count unpushed commit${if (count == 1) "" else "s"}"
        val status = when {
            replay && own != null -> "Replay onto ${names[index - 1]} and keep your $kept"
            replay -> "Replay onto ${names[index - 1]}"
            own == target -> "Keep your $kept"
            own != null -> "Use GitHub's version and keep your $kept on top"
            local == target -> "Up to date"
            else -> "Use GitHub's version"
        }
        row.copy(status = status, blocked = false, parent = parent, metadataChanged = recorded[name] != parent)
    }
    val blocked = result.any { it.blocked }
    val replay = if (blocked || rewritten.isEmpty()) null else StackReplay(
        StackEditSnapshot(stack.copy(layers = stack.layers.takeLast(names.size)), checkout, catalog, heads, bases),
        result.associate { it.name to it.status }, backup, rewritten, sources, start)
    return StackRestorePlan(stack, checkout, catalog, remote, result, backup, replay, update = true)
}
