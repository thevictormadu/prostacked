package dev.prostacked.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Files
import java.util.UUID

internal data class RestoreLayer(
    val name: String, val local: String, val remote: String, val parent: String,
    val status: String, val blocked: Boolean, val metadataChanged: Boolean,
    /** False for a layer that was never pushed. Its local tip is then also its [remote] tip. */
    val published: Boolean = true,
)

internal data class StackRestorePlan(
    val stack: PrStack, val checkout: String, val catalog: String, val remoteName: String,
    val layers: List<RestoreLayer>, val backup: String, val replay: StackReplay? = null,
    /** Follows branches GitHub rewrote, rather than comparing two copies that should match. */
    val update: Boolean = false,
) {
    val changed get() = replay != null || layers.any { it.local != it.remote || it.metadataChanged }
    val allowed get() = changed && layers.none { it.blocked }
}

internal fun trackedStack(catalog: JsonObject, stack: PrStack): JsonObject {
    require(catalog.int("schemaVersion") == 1) { "This gh-stack catalog version is not supported." }
    val full = stack.layers.map { it.branch }
    val active = stack.activeLayers().map { it.branch }
    return catalog.items("stacks").singleOrNull {
        val names = it.items("branches").map { b -> b.str("branch") }
        it.child("trunk").str("branch") == stack.base && (names == full || names == active)
    } ?: error("Local stack tracking differs from this view. Check out this stack and refresh first.")
}

/** The parent commit gh-stack last recorded for each active layer. */
internal fun recordedStackBases(git: GitWorkspace, stack: PrStack): Map<String, String> {
    val file = git.commonDir().resolve("gh-stack")
    if (!Files.isRegularFile(file)) return emptyMap()
    val tracked = runCatching { trackedStack(JsonParser.parseString(Files.readString(file)).asJsonObject, stack) }
        .getOrNull() ?: return emptyMap()
    return tracked.items("branches").takeLast(stack.activeLayers().size).associate { it.str("branch") to it.str("base") }
        .filterValues { it.matches(Regex("[0-9a-f]{40}|[0-9a-f]{64}")) }
}

internal fun brokenStackBases(git: GitWorkspace, stack: PrStack, local: Set<String>): Set<String> =
    recordedStackBases(git, stack).filter { (name, base) ->
        name in local && git.runner.run(git.root, listOf("git", "merge-base", "--is-ancestor", base, "refs/heads/$name")).code != 0
    }.keys

private fun PrStack.activeLayers() = layers.dropWhile { it.state.equals("merged", true) }

// Git patch IDs include surrounding context. For an independent single commit, also
// accept a clean replay that produces the exact remote tree, without touching the index.
internal fun GitWorkspace.matchesReplayedLayer(local: String, parent: String, target: String, token: Cancellation): Boolean {
    if (git("rev-list", "--count", "$target..$local") != "1") return false
    val base = git("show", "-s", "--format=%P", local)
    if (base.isBlank() || ' ' in base || git("show", "-s", "--format=%P", target) != parent) return false
    val replay = runner.run(root, listOf("git", "merge-tree", "--write-tree", "--merge-base=$base", parent, local),
        cancellation = token)
    return replay.code == 0 && replay.stdout.trim() == git("rev-parse", "$target^{tree}")
}

/**
 * Fetch only this stack. Layers without a PR may never have been pushed; they are compared with their own local tip.
 * Any other missing upstream must fail even if a tracking ref is cached.
 */
internal fun GitWorkspace.remoteRestorePlan(
    repo: Repository, stack: PrStack, token: Cancellation,
    backup: String = "refs/prostacked/restore/${UUID.randomUUID()}",
): StackRestorePlan {
    val checkout = runner.run(root, listOf("git", "symbolic-ref", "--quiet", "HEAD"), cancellation = token)
    require(checkout.code == 0) { "Check out a local branch such as ${stack.base} before restoring. HEAD is detached." }
    val names = stack.activeLayers().map { it.branch }
    require(names.isNotEmpty()) { "There are no active layers to restore." }
    require(names.distinct().size == names.size && stack.base !in names) { "Stack layers must be distinct from each other and the base." }
    require(stack.activeLayers().none { it.state.equals("merged", true) }) { "Merged layers must precede active layers." }
    val tracking = commonDir().resolve("gh-stack")
    require(Files.isRegularFile(tracking)) { "This repository has no local stack tracking. Check out the stack first." }
    val catalog = Files.readString(tracking)
    val branches = trackedStack(JsonParser.parseString(catalog).asJsonObject, stack).items("branches").takeLast(names.size)
    val remote = repo.remote
    require(remote in remotes() && !remote.startsWith('-')) { "Select a configured Git remote." }
    val all = listOf(stack.base) + names
    val withoutPr = stack.activeLayers().filter { it.pr == null }.map { it.branch }
    val unpublished = if (withoutPr.isEmpty()) emptySet() else {
        val found = runner.run(root, listOf("git", "ls-remote", "--heads", remote) + withoutPr.map { "refs/heads/$it" },
            cancellation = token).checked("Check for published branches").lines().map { it.substringAfter('\t').trim() }.toSet()
        withoutPr.filter { "refs/heads/$it" !in found }.toSet()
    }
    val specs = (all - unpublished).map { name ->
        require(name.isNotBlank() && !name.startsWith('-') && name != "HEAD") { "Invalid stack branch." }
        git("check-ref-format", "refs/heads/$name")
        val ref = "refs/remotes/$remote/$name"
        git("check-ref-format", ref)
        "+refs/heads/$name:$ref"
    }
    runner.run(root, listOf("git", "fetch", "--atomic", "--no-tags", "--no-prune", "--no-recurse-submodules",
        "--no-write-fetch-head", "--refmap=", remote) + specs, cancellation = token).checked("Fetch stack branches")
    val otherBranches = raw("worktree", "list", "--porcelain", "-z").split("\u0000\u0000")
        .filterNot { it.startsWith("worktree ${root.toRealPath()}\u0000") }
        .flatMap { it.split('\u0000') }.toSet()
    val heads = all.map { git("rev-parse", "--verify", "${if (it in unpublished) "refs/heads" else "refs/remotes/$remote"}/$it^{commit}") }
    val layers = names.mapIndexed { index, name ->
        token.check()
        require(runner.run(root, listOf("git", "symbolic-ref", "--quiet", "refs/heads/$name")).code == 1) {
            "Cannot restore a symbolic branch reference for $name."
        }
        val local = git("rev-parse", "--verify", "refs/heads/$name^{commit}")
        val target = heads[index + 1]
        val parent = heads[index]
        val localOnly = if (local == target) 0 else git("rev-list", "--count", "--left-only", "--cherry-pick", "$local...$target").toInt()
        val problem = when {
            "branch refs/heads/$name" in otherBranches -> "Checked out in another worktree"
            runner.run(root, listOf("git", "merge-base", "--is-ancestor", parent, target)).code != 0 ->
                if (name in unpublished) "Does not contain ${all[index]}" else "Remote branch does not contain ${all[index]}"
            localOnly > 0 && !matchesReplayedLayer(local, parent, target, token) -> "$localOnly local-only commit${if (localOnly == 1) "" else "s"} · inspect before restoring"
            else -> null
        }
        val metadata = branches[index].str("base") != parent
        val status = problem ?: when {
            local == target -> if (metadata) "Repair recorded base" else "Up to date"
            git("rev-list", "--count", "$target..$local") == "0" -> "Fast-forward to remote"
            else -> "Replace local commits with matching remote patches"
        }
        RestoreLayer(name, local, target, parent, status, problem != null, metadata, name !in unpublished)
    }
    fun updatePlan() = planUpdate(stack, names, layers, heads.first(), branches.associate { it.str("branch") to it.str("base") },
        otherBranches, catalog, checkout.stdout.trimEnd().removePrefix("refs/heads/"), remote, backup, token)
    // Only rewrite published history when both copies agree on every active tip.
    if (layers.all { it.local == it.remote && "branch refs/heads/${it.name}" !in otherBranches } &&
        layers.any { it.blocked }) {
        val merged = stack.layers.dropLast(names.size).lastOrNull()
        val recorded = branches.first().str("base")
        val boundary = merged?.let {
            val ref = "refs/heads/${it.branch}"
            val old = runner.run(root, listOf("git", "rev-parse", "--verify", "$ref^{commit}"))
            if (old.code == 0 && old.stdout.trim() == recorded) recorded else null
        }
        if (merged != null && boundary == null && !ancestor(heads.first(), heads[1])) {
            require(recorded.matches(Regex("[0-9a-f]{40}|[0-9a-f]{64}")) &&
                ancestor(recorded, heads[1]) && ancestor(recorded, heads.first())) {
                "Cannot verify the merged base of ${names.first()}. Review it manually."
            }
        }
        val replay = try {
            planReplay(stack.copy(layers = stack.activeLayers()), all.zip(heads).toMap(), catalog, token, backup, boundary)
        } catch (error: RuntimeException) {
            if (error is java.util.concurrent.CancellationException) throw error
            // A lower layer was rewritten and pushed on its own. Its earlier versions show where the next one starts.
            return updatePlan().takeIf { it.allowed } ?: throw error
        }
        return StackRestorePlan(stack, replay.snapshot.checkout, catalog, remote, layers.map {
            it.copy(status = replay.descriptions.getValue(it.name), blocked = false)
        }, backup, replay)
    }
    val divergent = layers.any { it.local != it.remote } && layers.any { !ancestor(it.parent, it.remote) }
    if (divergent || (layers.any { it.blocked } && layers.any { it.local != it.remote })) return updatePlan()
    return StackRestorePlan(stack, checkout.stdout.trimEnd().removePrefix("refs/heads/"), catalog, remote, layers, backup)
}
