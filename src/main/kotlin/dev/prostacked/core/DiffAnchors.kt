package dev.prostacked.core

/** Maps commentable line numbers from GitHub's patch, not editor offsets or a guessed diff position. */
object DiffAnchors {
    private val hunk = Regex("^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@.*")
    fun ranges(patch: String): Map<DiffSide, Set<Int>> {
        val left = mutableSetOf<Int>(); val right = mutableSetOf<Int>()
        var old = 0; var new = 0; var inHunk = false
        patch.lineSequence().forEach { line ->
            val match = hunk.matchEntire(line)
            if (match != null) { old = match.groupValues[1].toInt(); new = match.groupValues[3].toInt(); inHunk = true }
            else if (inHunk && line.isNotEmpty()) when (line[0]) {
                ' ' -> { left.add(old++); right.add(new++) }
                '-' -> left.add(old++)
                '+' -> right.add(new++)
            }
        }
        return mapOf(DiffSide.LEFT to left, DiffSide.RIGHT to right)
    }
    fun validate(anchor: LineAnchor, file: ChangedFile) {
        require(anchor.path == file.path)
        val patch = file.patch ?: error("GitHub did not return a commentable patch for this file.")
        val lines = ranges(patch).getValue(anchor.side)
        require((anchor.startLine..anchor.endLine).all { it in lines }) { "Select a contiguous range within the published diff." }
        // GitHub multiline threads cannot cross separate diff hunks.
        val chunks = patch.split(Regex("(?m)(?=^@@ )")).filter { it.startsWith("@@") }
        require(chunks.any { chunk -> (anchor.startLine..anchor.endLine).all { it in ranges(chunk).getValue(anchor.side) } }) {
            "A multiline comment must stay within one diff hunk."
        }
    }
    /** Base lines that were removed; unchanged base lines are commented on from the head side instead. */
    fun deletedLines(patch: String): Set<Int> {
        val deleted = mutableSetOf<Int>()
        var old = 0; var inHunk = false
        patch.lineSequence().forEach { line ->
            val match = hunk.matchEntire(line)
            if (match != null) { old = match.groupValues[1].toInt(); inHunk = true }
            else if (inHunk && line.isNotEmpty()) when (line[0]) {
                ' ' -> old++
                '-' -> deleted.add(old++)
            }
        }
        return deleted
    }
    /** New comments follow GitHub's review UI: head-side lines, or deleted lines on the base side. */
    fun validateNew(anchor: LineAnchor, file: ChangedFile) {
        validate(anchor, file)
        if (anchor.side == DiffSide.LEFT) require((anchor.startLine..anchor.endLine).all { it in deletedLines(file.patch.orEmpty()) }) {
            "Comment on unchanged lines from the changed side."
        }
    }
}
