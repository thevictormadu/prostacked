package dev.prostacked.ui

internal fun suggestionMarkdown(code: String): String {
    val fence = "`".repeat(maxOf(3, (Regex("`+").findAll(code).maxOfOrNull { it.value.length } ?: 0) + 1))
    return "$fence" + "suggestion\n$code\n$fence"
}

/** Selection ends are exclusive, so a trailing newline does not add another line to the comment. */
internal fun selectedLineRange(start: Int, end: Int, lineAt: (Int) -> Int): IntRange =
    lineAt(minOf(start, end))..lineAt((maxOf(start, end) - 1).coerceAtLeast(minOf(start, end)))
