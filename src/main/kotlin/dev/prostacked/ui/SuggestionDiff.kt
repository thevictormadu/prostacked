package dev.prostacked.ui

import com.intellij.util.diff.Diff
import com.intellij.util.diff.FilesTooBigForDiffException

private val tokens = Regex("""[\p{L}\p{N}_]+|[ \t]+|.""")
private fun changes(before: Array<String>, after: Array<String>): Diff.Change? = try {
    Diff.buildChanges(before, after)
} catch (_: FilesTooBigForDiffException) {
    Diff.Change(0, 0, before.size, after.size, null)
}

private fun codeText(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .replace("\t", "    ").replace(" ", "&nbsp;")

private fun highlight(before: String, after: String): Pair<String, String> {
    if (before.length + after.length > 4096) return codeText(before) to codeText(after)
    fun words(line: String) = tokens.findAll(line).map { it.value }.toList().toTypedArray()
    val left = words(before)
    val right = words(after)
    val edits = changes(left, right)?.toList().orEmpty()
    fun render(words: Array<String>, old: Boolean) = buildString {
        var index = 0
        fun until(end: Int) { while (index < end) append(codeText(words[index++])) }
        for (edit in edits) {
            val start = if (old) edit.line0 else edit.line1
            val count = if (old) edit.deleted else edit.inserted
            until(start)
            if (count == 0) continue
            append(if (old) "<span class='removed'>" else "<span class='added'>")
            until(start + count)
            append("</span>")
        }
        until(words.size)
    }
    return render(left, true) to render(right, false)
}

internal fun suggestionRows(original: String?, literal: String, removed: String, added: String): String = buildString {
    val left = original?.lines()?.toTypedArray() ?: emptyArray()
    val right = if (literal.isEmpty()) emptyArray() else literal.removeSuffix("\n").lines().toTypedArray()
    fun row(sign: String, code: String, color: String? = null) {
        val background = color?.let { " bgcolor=\"$it\"" }.orEmpty()
        append("<tr$background><td class='diff' valign='top' width='14'>$sign</td><td class='diff'>${code.ifEmpty { "&nbsp;" }}</td></tr>")
    }
    var index = 0
    fun context(end: Int) { while (index < end) row("&nbsp;", codeText(left[index++])) }
    for (edit in changes(left, right)?.toList().orEmpty()) {
        context(edit.line0)
        val paired = List(minOf(edit.deleted, edit.inserted)) { highlight(left[index + it], right[edit.line1 + it]) }
        repeat(edit.deleted) { row("−", paired.getOrNull(it)?.first ?: codeText(left[index + it]), removed) }
        repeat(edit.inserted) { row("+", paired.getOrNull(it)?.second ?: codeText(right[edit.line1 + it]), added) }
        index += edit.deleted
    }
    context(left.size)
}
