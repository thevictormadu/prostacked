package dev.prostacked.ui

import com.intellij.ide.BrowserUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import dev.prostacked.core.LineAnchor
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HtmlBlock
import org.commonmark.node.Node
import org.commonmark.parser.Parser
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.HtmlRenderer
import java.awt.Color
import javax.swing.JEditorPane
import javax.swing.UIManager
import javax.swing.event.HyperlinkEvent

/** Render suggestion fences in place, leaving surrounding Markdown in its original order. */
internal fun inlineCommentHtml(markdown: String, original: String?, anchor: LineAnchor?): String {
    fun hex(color: Color) = "#%06x".format(color.rgb and 0xFFFFFF)
    fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val foreground = hex(UIManager.getColor("Label.foreground") ?: JBColor.BLACK)
    val muted = hex(JBColor(0x73767C, 0x8B8D98))
    val codeBackground = hex(JBColor(0xEFF0F2, 0x343639))
    val removed = hex(JBColor(0xFFEBE9, 0x482B30))
    val added = hex(JBColor(0xDAFBE1, 0x253F2D))
    val renderer = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).nodeRendererFactory { context ->
        object : NodeRenderer {
            override fun getNodeTypes(): Set<Class<out Node>> = setOf(FencedCodeBlock::class.java, org.commonmark.node.HtmlInline::class.java, HtmlBlock::class.java)
            override fun render(node: Node) {
                if (node is org.commonmark.node.HtmlInline) { context.writer.raw(safeGitHubHtml(node.literal)); return }
                if (node is HtmlBlock) { context.writer.raw(safeGitHubHtml(node.literal)); return }
                val block = node as FencedCodeBlock
                // Other fenced languages retain ordinary code-block rendering.
                if (block.info?.trim() != "suggestion") {
                    context.writer.raw("<pre><code>${escape(block.literal)}</code></pre>")
                    return
                }
                val location = anchor?.let { if (it.startLine == it.endLine) " · line ${it.endLine}" else " · lines ${it.startLine}–${it.endLine}" }.orEmpty()
                context.writer.raw("<table width=\"100%\" cellspacing=\"0\" cellpadding=\"4\" style=\"border: 1px solid ${hex(JBColor.border())}\"><tr><td colspan=\"2\"><font color=\"$muted\" size=\"2\">Suggested change$location</font></td></tr>")
                fun lines(text: String, sign: String, background: String) {
                    text.split('\n').forEach { line ->
                        val code = escape(line).replace("\t", "    ").replace(" ", "&nbsp;").ifEmpty { "&nbsp;" }
                        context.writer.raw("<tr bgcolor=\"$background\"><td width=\"16\"><code>$sign</code></td><td><code>$code</code></td></tr>")
                    }
                }
                if (original != null) lines(original, "−", removed)
                else context.writer.raw("<tr><td colspan=\"2\"><font color=\"$muted\">Original code unavailable</font></td></tr>")
                // CommonMark adds the closing newline; it is not an extra replacement line.
                lines(block.literal.removeSuffix("\n"), "+", added)
                context.writer.raw("</table>")
            }
        }
    }.build()
    val body = renderer.render(commentMarkdownDocument(markdown)).replace(Regex("<img[^>]*>")) { safeMarkdownImage(it.value) }
    return "<html><head><style>body { color: $foreground; margin: 0; } p { margin-top: 4px; margin-bottom: 8px; } td { color: $foreground; } code { font-family: monospace; background-color: $codeBackground; } pre { background-color: $codeBackground; padding: 8px; margin-top: 6px; margin-bottom: 8px; } a { color: #6c9cfa; }</style></head><body>$body</body></html>"
}

/** Shared by inline comments and the summary so publication metadata never becomes visible prose. */
internal fun commentMarkdownDocument(markdown: String): Node {
    val document = Parser.builder().build().parse(markdown)
    var child = document.firstChild
    while (child != null) {
        val next = child.next
        // Publication receipts are hidden metadata, not comment prose. Keep code examples intact.
        if (child is HtmlBlock && Regex("<!-- prostacked:[A-Za-z0-9-]+ -->\\s*").matches(child.literal)) child.unlink()
        child = next
    }
    return document
}

internal fun inlineCommentBody(markdown: String, original: String?, anchor: LineAnchor?) = JEditorPane("text/html", "").apply {
    isEditable = false; isOpaque = false; border = JBUI.Borders.empty(2, 0)
    putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
    font = UIManager.getFont("Label.font").deriveFont(java.awt.Font.PLAIN)
    editorKit = MarkdownImageEditorKit()
    text = inlineCommentHtml(markdown, original, anchor)
    addHyperlinkListener { event ->
        if (event.eventType == HyperlinkEvent.EventType.ACTIVATED && event.url?.protocol in setOf("http", "https")) BrowserUtil.browse(event.url.toString())
    }
}
