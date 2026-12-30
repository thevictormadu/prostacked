package dev.prostacked.core

import java.nio.file.Files
import java.util.UUID

internal data class StackReplay(
    val snapshot: StackEditSnapshot,
    val descriptions: Map<String, String>,
    val backup: String,
    val rewritten: Set<String>,
    /** Commit ranges that make up a layer when it is more than its own branch. */
    val sources: Map<String, List<String>> = emptyMap(),
    /** Where the first layer starts, when that isn't the trunk's tip. */
    val start: String? = null,
) {
    val edits get() = snapshot.stack.layers.map { StackEditLayer(it.branch, sources[it.branch] ?: listOf(it.branch)) }
    val changes get() = descriptions.filterKeys { it in rewritten }
}

internal fun GitWorkspace.ancestor(base: String, tip: String): Boolean {
    val result = runner.run(root, listOf("git", "merge-base", "--is-ancestor", base, tip))
    if (result.code != 1) result.checked("Check branch ancestry")
    return result.code == 0
}

// A common ancestor alone is insufficient. A partial shared layer may contain
// someone else's work. Accept a complete earlier tip or a fork on the trunk.
internal fun GitWorkspace.planReplay(
    stack: PrStack, heads: Map<String, String>, catalog: String, token: Cancellation,
    backup: String, mergedParent: String? = null,
): StackReplay {
    require(git("rev-parse", "--is-shallow-repository") == "false") { "Fetch full history before repairing this stack." }
    val trunk = heads.getValue(stack.base)
    val earlier = linkedMapOf(stack.base to trunk)
    val bases = linkedMapOf<String, String>()
    val descriptions = linkedMapOf<String, String>()
    val rewritten = linkedSetOf<String>()
    for (layer in stack.layers) {
        token.check()
        val name = layer.branch
        val tip = heads.getValue(name)
        val parent = earlier.keys.last()
        val expected = earlier.getValue(parent)
        val candidates = earlier.values.map { previous ->
            val common = git("merge-base", "--all", previous, tip)
            require('\n' !in common) { "Multiple merge bases for $name. Review the history manually." }
            common
        }.distinct()
        val fork = candidates.singleOrNull { base -> candidates.all { it == base || ancestor(it, base) } }
            ?: error("Ambiguous ancestry for $name. Review its commits manually.")
        val base = when {
            mergedParent != null && parent == stack.base && !ancestor(trunk, tip) && ancestor(mergedParent, tip) -> mergedParent
            fork in earlier.values || ancestor(fork, trunk) -> fork
            else -> error("$name shares only part of a lower layer. Review its commits manually.")
        }
        bases[name] = base
        if (rewritten.isNotEmpty() || base != expected) rewritten.add(name)
        descriptions[name] = if (name !in rewritten) "Already based on $parent" else {
            val range = "$base..$tip"
            require(git("rev-list", "--merges", range).isBlank()) { "$name contains merge commits. Review it manually." }
            val count = git("rev-list", "--count", range).toInt()
            require(count > 0 || base == expected) { "$name has no independent commits. Check the order and merged layers." }
            require(earlier.values.none { prior -> prior != base &&
                git("cherry", prior, tip, base).lineSequence().any { it.startsWith("-") }
            }) { "$name duplicates changes in a lower layer. Review its commits manually." }
            val from = earlier.entries.firstOrNull { it.value == base }?.key ?: base.take(10)
            "Replay $count commit${if (count == 1) "" else "s"} from $from onto $parent"
        }
        earlier[name] = tip
    }
    return StackReplay(StackEditSnapshot(stack, branch(), catalog, heads, bases), descriptions, backup, rewritten)
}

internal fun GitWorkspace.composerReplay(base: String, names: List<String>, token: Cancellation,
    backup: String = "refs/prostacked/restore/${UUID.randomUUID()}"): StackReplay? {
    val local = branches().toSet()
    val existing = names.filter { it in local }
    if (existing.isEmpty()) return null
    require(base in local && base !in names && names.distinct().size == names.size)
    for (name in names + base) {
        require(name.isNotBlank() && !name.startsWith('-') && name != "HEAD") { "Choose a valid branch name." }
        git("check-ref-format", "refs/heads/$name")
    }
    val heads = (listOf(base) + existing).associateWith { git("rev-parse", "--verify", "refs/heads/$it^{commit}") }
    if (heads.values.zipWithNext().all { (a, b) -> ancestor(a, b) }) return null
    val foreign = raw("worktree", "list", "--porcelain", "-z").split("\u0000\u0000")
        .filterNot { it.startsWith("worktree ${root.toRealPath()}\u0000") }.flatMap { it.split('\u0000') }
    existing.forEach {
        require("branch refs/heads/$it" !in foreign) { "$it is checked out in another worktree." }
        require(runner.run(root, listOf("git", "symbolic-ref", "--quiet", "refs/heads/$it")).code == 1)
    }
    val catalog = commonDir().resolve("gh-stack")
    return planReplay(PrStack(null, base, existing.map { StackLayer(it, null) }), heads,
        if (Files.exists(catalog)) Files.readString(catalog) else "", token, backup)
}
