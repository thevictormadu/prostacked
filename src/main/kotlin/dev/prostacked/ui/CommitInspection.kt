package dev.prostacked.ui

import dev.prostacked.core.ChangedFile
import dev.prostacked.core.CreationDiffPreview

/** Historical navigation must never overwrite the saved full-review position. */
internal data class CommitInspection(val preview: CreationDiffPreview, val path: String?)

internal val WorkspaceState.displayedPath: String?
    get() = if (inspection == null) selectedDiffPath else inspection.path

internal fun WorkspaceState.switchComparison(preview: CreationDiffPreview?): WorkspaceState {
    val files = preview?.files ?: snapshot?.files.orEmpty()
    val path = comparisonPath(files, displayedPath, selectedDiffPath)
    return copy(
        inspection = preview?.let { CommitInspection(it, path) },
        selectedDiffPath = if (preview == null) path else selectedDiffPath,
        reviewCommentTarget = null, reviewDetails = true,
    )
}

internal fun comparisonPath(files: List<ChangedFile>, current: String?, saved: String?): String? =
    files.firstOrNull { it.path == current }?.path
        ?: files.firstOrNull { it.previousPath != null && it.previousPath == current }?.path
        ?: files.firstOrNull { it.path == saved }?.path
        ?: files.minOfOrNull { it.path }

internal fun WorkspaceState.commitScope() = snapshot?.pr?.let {
    listOf(repository, account, it.number, it.headSha, it.base, it.baseSha)
}

internal fun WorkspaceState.validateInspection(previous: WorkspaceState): WorkspaceState {
    if (inspection == null || previous.commitScope() == commitScope()) return this
    if (snapshot == null || snapshot.pr.number != previous.snapshot?.pr?.number) return copy(inspection = null)
    return switchComparison(null)
}
