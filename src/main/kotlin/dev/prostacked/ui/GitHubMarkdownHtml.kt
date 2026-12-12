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
    .escapeHtml(true).sanitizeUrls(true)
    .nodeRendererFactory { context ->
        object : NodeRenderer {
            override fun getNodeTypes(): Set<Class<out Node>> = setOf(HtmlInline::class.java, HtmlBlock::class.java)
            override fun render(node: Node) {
                val literal = when (node) { is HtmlInline -> node.literal; is HtmlBlock -> node.literal; else -> return }
                context.writer.raw(safeGitHubHtml(literal))
            }
        }
    }.build().render(org.commonmark.parser.Parser.builder().build().parse(markdown))
    .replace(Regex("<img[^>]*>"), "[image]")

/** Emit only formatting tags and absolute HTTP(S) links. All other markup remains escaped text. */
internal fun safeGitHubHtml(fragment: String): String {
    fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val formatting = Regex("</?(?:sub|sup|strong|b|em|i|s|del|code|pre|p|div|span|ul|ol|li|blockquote|br|hr)\\s*/?>", RegexOption.IGNORE_CASE)
    val anchor = Regex("<a\\s+href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')\\s*>", RegexOption.IGNORE_CASE)
    val tokens = Regex("<!--[\\s\\S]*?-->|<[^>]*>")
    return buildString {
        var offset = 0
        tokens.findAll(fragment).forEach { match ->
            append(escape(fragment.substring(offset, match.range.first)))
            val tag = match.value
            val link = anchor.matchEntire(tag)
            when {
                tag.startsWith("<!--") -> Unit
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
        append(escape(fragment.substring(offset)))
    }
}
