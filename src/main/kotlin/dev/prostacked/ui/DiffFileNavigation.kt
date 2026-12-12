package dev.prostacked.ui

import dev.prostacked.core.ChangedFile

/** Match the changed-file tree's alphabetical order, including renamed and deleted files. */
internal class DiffFileNavigation(files: List<ChangedFile>, selectedPath: String?) {
    val files = files.sortedBy { it.path }
    val index = this.files.indexOfFirst { it.path == selectedPath }
    val label get() = "${index + 1}/${files.size} files"
    fun adjacent(delta: Int): ChangedFile? = if (index < 0) null else files.getOrNull(index + delta)

    fun selectionAfterRefresh(updated: List<ChangedFile>, selectedPath: String?): String? {
        if (selectedPath == null || updated.isEmpty()) return null
        if (updated.any { it.path == selectedPath }) return selectedPath
        return updated.sortedBy { it.path }[index.coerceAtLeast(0).coerceAtMost(updated.lastIndex)].path
    }
}
