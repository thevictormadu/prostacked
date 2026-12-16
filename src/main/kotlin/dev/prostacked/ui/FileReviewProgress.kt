package dev.prostacked.ui

import dev.prostacked.core.ChangedFile

internal fun fileReviewProgress(files: List<ChangedFile>): String {
    val total = if (files.size == 1) "1 file" else "${files.size} files"
    if (files.isEmpty() || files.any { it.viewed == null }) return total
    return "Viewed ${files.count { it.viewed == true }} of $total"
}
