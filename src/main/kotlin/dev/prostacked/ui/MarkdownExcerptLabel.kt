package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import org.commonmark.node.*
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints

internal data class MarkdownExcerptRun(val text: String, val style: Int = Font.PLAIN, val code: Boolean = false, val link: Boolean = false)

/** Flatten Markdown blocks into a short preview while retaining inline formatting. No HTML or URLs are loaded. */
internal fun markdownExcerptRuns(markdown: String, limit: Int = 155): List<MarkdownExcerptRun> {
    val runs = mutableListOf<MarkdownExcerptRun>()
    var length = 0
    var truncated = false
    fun append(raw: String, style: Int, code: Boolean = false, link: Boolean = false) {
        var text = raw.replace(Regex("\\s+"), " ")
        if (runs.isEmpty() || runs.last().text.endsWith(' ')) text = text.trimStart()
        if (text.isEmpty()) return
        val remaining = (limit - length).coerceAtLeast(0)
        if (text.length > remaining) truncated = true
        text = text.take(remaining)
        if (text.isNotEmpty()) { runs.add(MarkdownExcerptRun(text, style, code, link)); length += text.length }
    }
    fun walk(node: Node, style: Int = Font.PLAIN, link: Boolean = false) {
        when (node) {
            is Text -> append(node.literal, style, link = link)
            is Code -> append(node.literal, style, code = true)
            is FencedCodeBlock -> append(node.literal, style, code = true)
            is IndentedCodeBlock -> append(node.literal, style, code = true)
            is SoftLineBreak, is HardLineBreak -> append(" ", style)
            is HtmlInline -> if (!node.literal.startsWith("<!--")) append(node.literal, style)
            is HtmlBlock -> if (!node.literal.trimStart().startsWith("<!--")) append(node.literal, style)
            else -> {
                val childStyle = style or when (node) {
                    is StrongEmphasis, is Heading -> Font.BOLD
                    is Emphasis -> Font.ITALIC
                    else -> Font.PLAIN
                }
                var child = node.firstChild
                while (child != null) { walk(child, childStyle, link || node is Link); child = child.next }
            }
        }
        if (node is Block) append(" ", Font.PLAIN)
    }
    walk(commentMarkdownDocument(markdown))
    while (runs.lastOrNull()?.text?.isBlank() == true) runs.removeAt(runs.lastIndex)
    if (runs.isNotEmpty()) runs[runs.lastIndex] = runs.last().let { it.copy(text = it.text.trimEnd()) }
    if (truncated) runs.add(MarkdownExcerptRun("…"))
    return runs
}

/** A single-line renderer with real ellipsis, unlike Swing HTML labels which expand on hover. */
internal class MarkdownExcerptLabel : JBLabel() {
    private var markdown: String? = null
    private var runs = emptyList<MarkdownExcerptRun>()
    init { putClientProperty("html.disable", true) }
    fun setMarkdown(value: String) {
        if (markdown == value) return
        markdown = value
        runs = markdownExcerptRuns(value).ifEmpty { listOf(MarkdownExcerptRun("Empty comment")) }
        text = runs.joinToString("") { it.text }
    }
    private fun runFont(run: MarkdownExcerptRun): Font = if (run.code)
        Font(Font.MONOSPACED, run.style, font.size).deriveFont(font.size2D) else font.deriveFont(run.style)
    private fun runWidth(run: MarkdownExcerptRun) = getFontMetrics(runFont(run)).stringWidth(run.text) + if (run.code) JBUI.scale(6) else 0
    override fun getPreferredSize(): Dimension = Dimension(runs.sumOf(::runWidth), getFontMetrics(font).height + JBUI.scale(4))
    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        val overflow = runs.sumOf(::runWidth) > width
        val ellipsisWidth = getFontMetrics(font).stringWidth("…")
        val textWidth = if (overflow) (width - ellipsisWidth).coerceAtLeast(0) else width
        val baseline = (height - getFontMetrics(font).height) / 2 + getFontMetrics(font).ascent
        val clip = graphics.clip
        graphics.clipRect(0, 0, textWidth, height)
        var x = 0
        for (run in runs) {
            if (x >= textWidth) break
            val runWidth = runWidth(run)
            graphics.font = runFont(run)
            val padding = if (run.code) JBUI.scale(3) else 0
            if (run.code) {
                graphics.color = JBColor(0xE6E8EB, 0x343639)
                graphics.fillRoundRect(x, 0, runWidth, height, JBUI.scale(5), JBUI.scale(5))
            }
            graphics.color = foreground
            graphics.drawString(run.text, x + padding, baseline)
            if (run.link) graphics.drawLine(x, baseline + 1, x + runWidth, baseline + 1)
            x += runWidth
        }
        graphics.clip = clip
        if (overflow) {
            graphics.font = font; graphics.color = foreground
            graphics.drawString("…", textWidth, baseline)
        }
        graphics.dispose()
    }
}
