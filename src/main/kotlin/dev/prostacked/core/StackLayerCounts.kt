package dev.prostacked.core

/** Counts describe the delta against the layer immediately below, not the whole stack. */
data class StackLayerCounts(val files: Int, val commits: Int) {
    fun text(compact: Boolean = false) = "$files ${if (files == 1) "file" else "files"}${if (compact) "" else " changed"} · $commits ${if (commits == 1) "commit" else "commits"}"
}

fun GitWorkspace.layerCounts(parent: String, branch: String, token: Cancellation = Cancellation()): StackLayerCounts {
    val range = "$parent...$branch"
    val files = runner.run(root, listOf("git", "diff", "--name-only", "-z", range), cancellation = token).checked("Count changed files")
        .split('\u0000').count { it.isNotEmpty() }
    val commits = runner.run(root, listOf("git", "rev-list", "--count", "$parent..$branch"), cancellation = token).checked("Count commits").trim().toInt()
    return StackLayerCounts(files, commits)
}
