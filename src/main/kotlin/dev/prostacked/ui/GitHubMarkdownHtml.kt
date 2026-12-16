package dev.prostacked.ui

import com.intellij.openapi.util.text.StringUtil
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Node
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.HtmlRenderer
import java.net.URI

/** GitHub descriptions may contain small HTML fragments, such as the Stacks CLI's subscript footer. */
internal fun githubMarkdownHtml(markdown: String): String = HtmlRenderer.builder()
    .extensions(listOf(org.commonmark.ext.gfm.tables.TablesExtension.create()))
    .escapeHtml(true).sanitizeUrls(true)
    .nodeRendererFactory { context ->
        object : NodeRenderer {
            override fun getNodeTypes(): Set<Class<out Node>> = setOf(HtmlInline::class.java, HtmlBlock::class.java)
            override fun render(node: Node) {
                val literal = when (node) { is HtmlInline -> node.literal; is HtmlBlock -> node.literal; else -> return }
                if (node is HtmlBlock && Regex("</?(?:details|summary)\\b", RegexOption.IGNORE_CASE).containsMatchIn(literal)) {
                    // Swing HTML has no disclosure widget. Expand sections and reparse their Markdown,
                    // which CommonMark otherwise treats as one opaque HTML block.
                    val expanded = literal.replace(Regex("<summary\\b[^>]*>([\\s\\S]*?)</summary\\s*>", RegexOption.IGNORE_CASE)) {
                        "\n\n" + it.groupValues[1].trim().let { title -> if (title.startsWith("**")) title else "**$title**" } + "\n\n"
                    }.replace(Regex("</?details\\b[^>]*>", RegexOption.IGNORE_CASE), "\n\n")
                    context.writer.raw(if (expanded != literal) githubMarkdownHtml(expanded) else safeGitHubHtml(literal))
                } else context.writer.raw(safeGitHubHtml(literal))
            }
        }
    }.build().render(org.commonmark.parser.Parser.builder().extensions(listOf(org.commonmark.ext.gfm.tables.TablesExtension.create())).build().parse(markdown))
    .replace(Regex("<img[^>]*>")) { safeMarkdownImage(it.value) }

/** Emit only formatting tags and absolute HTTP(S) links. All other markup remains escaped text. */
internal fun safeGitHubHtml(fragment: String): String {
    fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val formatting = Regex("</?(?:h[1-6]|sub|sup|strong|b|em|i|s|del|code|pre|p|div|span|ul|ol|li|blockquote|br|hr)\\s*/?>", RegexOption.IGNORE_CASE)
    val anchor = Regex("<a\\s+href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')\\s*>", RegexOption.IGNORE_CASE)
    val tokens = Regex("<!--[\\s\\S]*?-->|<[^>]*>")
    return buildString {
        var offset = 0
        tokens.findAll(fragment).forEach { match ->
            append(escape(StringUtil.unescapeXmlEntities(fragment.substring(offset, match.range.first))))
            val tag = match.value
            val link = anchor.matchEntire(tag)
            when {
                tag.startsWith("<!--") -> Unit
                Regex("</?(?:picture|source|details)\\b[^>]*>", RegexOption.IGNORE_CASE).matches(tag) -> Unit
                Regex("<summary\\b[^>]*>", RegexOption.IGNORE_CASE).matches(tag) -> append("<b>")
                tag.equals("</summary>", true) -> append("</b><br>")
                Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE).matches(tag) -> {
                    append(safeMarkdownImage(tag))
                }
                formatting.matches(tag) -> append(tag.lowercase())
                tag.equals("</a>", true) -> append("</a>")
                link != null -> {
                    val href = StringUtil.unescapeXmlEntities(link.groupValues[1].ifEmpty { link.groupValues[2] })
                    val uri = runCatching { URI(href) }.getOrNull()
                    if (uri?.scheme?.lowercase() in setOf("http", "https") && !uri?.host.isNullOrBlank())
                        append("<a href=\"").append(escape(href)).append("\">")
                }
                else -> append(escape(tag))
            }
            offset = match.range.last + 1
        }
        append(escape(StringUtil.unescapeXmlEntities(fragment.substring(offset))))
    }
}

/** Keep image markup narrowly scoped: no local files, scripts, or event attributes. */
internal fun safeMarkdownImage(tag: String): String {
    fun attribute(name: String): String = Regex("\\b$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE)
        .find(tag)?.let { StringUtil.unescapeXmlEntities(it.groupValues[1].ifEmpty { it.groupValues[2] }) }.orEmpty()
    fun escape(value: String) = StringUtil.escapeXmlEntities(value)
    val src = attribute("src")
    val alt = attribute("alt").ifBlank { "Image" }
    val uri = runCatching { URI(src) }.getOrNull()
    if (uri?.scheme?.lowercase() !in setOf("https", "http") || uri?.host.isNullOrBlank()) return escape(alt)
    val dimensions = listOf("width", "height").mapNotNull { name ->
        attribute(name).toIntOrNull()?.takeIf { it in 1..1200 }?.let { " $name=\"$it\"" }
    }.joinToString("")
    return "<img src=\"${escape(src)}\" alt=\"${escape(alt)}\"$dimensions>"
}
