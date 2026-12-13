package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JList
import javax.swing.SwingUtilities
import kotlin.test.*

class MarkdownExcerptLabelTest {
    @Test fun `preview renders inline formatting and link labels without exposing Markdown markers`() {
        val runs = markdownExcerptRuns("Use `submit` with **unique** and *stable* IDs. See [details](https://example.com).")
        assertEquals("Use submit with unique and stable IDs. See details.", runs.joinToString("") { it.text })
        assertTrue(runs.single { it.text == "submit" }.code)
        assertEquals(Font.BOLD, runs.single { it.text == "unique" }.style)
        assertEquals(Font.ITALIC, runs.single { it.text == "stable" }.style)
        assertTrue(runs.single { it.text == "details" }.link)
    }
    @Test fun `block previews flatten code and hide publication receipts without losing code syntax`() {
        val runs = markdownExcerptRuns("# Heading\n\n```python\nif x < 3:\n    submit()\n```\n\n<!-- prostacked:abc-123 -->")
        assertEquals("Heading if x < 3: submit()", runs.joinToString("") { it.text })
        assertTrue(runs.any { it.code && it.text.contains("<") })
        val limited = markdownExcerptRuns("**" + "Long comment ".repeat(50) + "**")
        assertTrue(limited.joinToString("") { it.text }.endsWith("…"))
        assertTrue(limited.sumOf { it.text.length } <= 156)
    }
    @Test fun `formatted previews stay one line when narrow and render inside the card`() {
        SwingUtilities.invokeAndWait {
            val label = MarkdownExcerptLabel().apply {
                font = Font(Font.DIALOG, Font.PLAIN, 13)
                setMarkdown("`submit` is **not idempotent**. Check *existing orders* before retrying.")
            }
            val height = label.preferredSize.height
            label.setSize(140, height)
            assertEquals(height, label.preferredSize.height)
            val list = JList<String>().apply {
                font = label.font
                background = Color.WHITE; foreground = Color(0x202124)
            }
            val row = CommentListRow().apply {
                update(list, "`submit` is **not idempotent**. Check *existing orders* before retrying.",
                    "thevictormadu · 2 replies · checkout.py:22", false)
                setSize(440, preferredSize.height)
                doLayout()
                components.filterIsInstance<java.awt.Container>().forEach { it.doLayout() }
            }
            val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics(); row.paint(graphics); graphics.dispose()
            val path = Path.of("build/reports/ui/markdown-comment-preview.png")
            Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
        }
    }
}
