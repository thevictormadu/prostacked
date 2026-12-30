package dev.prostacked.ui

private val trailingReceipt = Regex("\\s*<!-- prostacked:[A-Za-z0-9-]+ -->\\s*$")
private val inlineMarkdown = Regex("[\\\\`*\\[\\]<>~]|(?<![A-Za-z0-9])_|_(?![A-Za-z0-9])")
private val blockMarkdown = Regex("^(\\s*)(?:([#+-])|(\\d+)([.)]))(?=\\s|#|$)")

/**
 * Quote a published comment. The whole comment keeps its Markdown. A selection comes from rendered text, so its
 * symbols are escaped: GitHub would otherwise drop the type argument of a quoted List<T>.
 */
internal fun quoteMarkdown(body: String, selection: String?): String {
    val selected = selection?.replace('\u00a0', ' ')?.takeIf(String::isNotBlank)
    val source = selected?.lines()?.joinToString("\n", transform = ::escapeMarkdown) ?: body.replace(trailingReceipt, "")
    return source.lines().dropWhile(String::isBlank).dropLastWhile(String::isBlank)
        .joinToString("\n") { if (it.isBlank()) ">" else "> $it" }
}

private fun escapeMarkdown(line: String) = line.replace(inlineMarkdown) { "\\" + it.value }
    .replace(blockMarkdown) { match ->
        val (indent, symbol, number, delimiter) = match.destructured
        indent + if (symbol.isNotEmpty()) "\\$symbol" else "$number\\$delimiter"
    }

/** Add a quote after the caret's line, separated by blank lines. Returns the new text and where to type the reply. */
internal fun insertQuote(text: String, caret: Int, quote: String): Pair<String, Int> {
    val lineEnd = text.indexOf('\n', caret.coerceIn(0, text.length)).let { if (it < 0) text.length else it }
    val before = text.substring(0, lineEnd).trimEnd()
    val after = text.substring(lineEnd).trimStart('\n')
    val start = (if (before.isEmpty()) "" else "$before\n\n") + quote + "\n\n"
    return start + (if (after.isBlank()) "" else "\n\n$after") to start.length
}
