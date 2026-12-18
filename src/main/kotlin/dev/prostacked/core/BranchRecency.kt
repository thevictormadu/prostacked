package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path

/** A branch with its last activity in epoch seconds (0 when unknown). */
data class BranchRef(val name: String, val ref: String, val local: Boolean, val updated: Long = 0) {
    override fun toString() = name
}

data class RemoteBranches(val branches: List<BranchRef>, val default: String?)

internal const val BRANCH_REF_FORMAT = "%(refname)%09%(committerdate:unix)"

/** Parses `for-each-ref --format=BRANCH_REF_FORMAT` output; local branches also count recent reflog activity. */
internal fun parseBranchRefs(output: String, remote: String?, activity: Map<String, Long> = emptyMap()): List<BranchRef> =
    output.lines().mapNotNull { line ->
        val ref = line.substringBefore('\t').trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val committed = line.substringAfter('\t', "").trim().toLongOrNull() ?: 0
        when {
            ref.startsWith("refs/heads/") -> ref.removePrefix("refs/heads/").let { name ->
                BranchRef(name, ref, true, maxOf(committed, activity[name] ?: 0))
            }
            remote != null && ref.startsWith("refs/remotes/$remote/") && ref != "refs/remotes/$remote/HEAD" ->
                BranchRef(ref.removePrefix("refs/remotes/$remote/"), ref, false, committed)
            else -> null
        }
    }

/** Newest first (name breaks ties); a name present locally and remotely appears once, as the local ref with the newer time. */
fun List<BranchRef>.byRecency(): List<BranchRef> = groupBy { it.name }.values
    .map { same -> (same.firstOrNull { it.local } ?: same.first()).copy(updated = same.maxOf { it.updated }) }
    .sortedWith(compareByDescending<BranchRef> { it.updated }.thenBy { it.name })

fun List<String>.byRecency(refs: List<BranchRef>): List<String> {
    val updated = refs.groupBy { it.name }.mapValues { (_, same) -> same.maxOf { it.updated } }
    return sortedWith(compareByDescending<String> { updated[it] ?: 0 }.thenBy { it })
}

/** Moves the named entries (in the given order) to the top, keeping the rest in place. */
fun <T> List<T>.pinned(vararg names: String?, name: (T) -> String): List<T> {
    val wanted = names.filterNotNull().filter { it.isNotEmpty() }.distinct()
    val top = wanted.mapNotNull { pin -> firstOrNull { name(it) == pin } }
    return top + filterNot { it in top }
}

/**
 * Latest local activity per branch from reflogs: commits, resets and creation (the branch reflog), and switches (HEAD's).
 * A branch freshly created from an old commit then still counts as recent. Missing reflogs simply contribute nothing.
 */
internal fun reflogActivity(commonDir: Path, gitDir: Path): Map<String, Long> {
    val activity = mutableMapOf<String, Long>()
    fun note(name: String, time: Long?) { if (time != null && time > (activity[name] ?: 0)) activity[name] = time }
    val heads = commonDir.resolve("logs/refs/heads")
    if (Files.isDirectory(heads)) Files.walk(heads).use { paths ->
        paths.filter { Files.isRegularFile(it) }.forEach { file ->
            val name = heads.relativize(file).joinToString("/")
            runCatching { Files.readAllLines(file).lastOrNull { it.isNotBlank() } }.getOrNull()?.let { note(name, reflogTime(it)) }
        }
    }
    val head = gitDir.resolve("logs/HEAD")
    if (Files.isRegularFile(head)) runCatching { Files.readAllLines(head) }.getOrDefault(emptyList()).takeLast(2000).forEach { line ->
        val target = line.substringAfter('\t', "").takeIf { it.startsWith("checkout: moving from ") }?.substringAfterLast(" to ")
        if (target != null) note(target, reflogTime(line))
    }
    return activity
}

/** "<old> <new> Name <email> <time> <zone>\t<message>" → time. */
internal fun reflogTime(line: String): Long? = line.substringBefore('\t').trim().split(' ').let { it.getOrNull(it.size - 2) }?.toLongOrNull()
