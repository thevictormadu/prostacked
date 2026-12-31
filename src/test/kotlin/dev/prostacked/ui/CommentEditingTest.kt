package dev.prostacked.ui

import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.PlatformDataKeys
import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Container
import java.awt.image.BufferedImage
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class CommentEditingTest {
    private fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
    private fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
    private fun fit(c: JComponent, width: Int) { repeat(3) { c.setSize(width, c.preferredSize.height); layout(c) } }
    private fun save(c: JComponent, name: String) {
        val image = BufferedImage(c.width, c.height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics(); c.paint(g); g.dispose()
        val output = Path.of("build/reports/ui/$name.png"); Files.createDirectories(output.parent); ImageIO.write(image, "png", output.toFile())
    }

    @Test fun `editing keys in an embedded comment never resolve to the diff editor`() {
        val hidden = mutableSetOf<Any?>()
        val sink = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(DataSink::class.java)) { _, method, args ->
            if (method.name == "setNull") hidden.add(args[0])
            null
        } as DataSink
        DiffCommentHost(JTextArea()).uiDataSnapshot(sink)
        assertTrue(hidden.containsAll(listOf(CommonDataKeys.EDITOR, CommonDataKeys.HOST_EDITOR, PlatformDataKeys.PASTE_PROVIDER, PlatformDataKeys.COPY_PROVIDER)))
    }

    @Test fun `comment box grows past ten rows with wrapped text and shrinks again`() {
        SwingUtilities.invokeAndWait {
            val draft = ReviewDraft(account = "me", repo = "acme/app", pr = 7, kind = DraftKind.GENERAL, body = "")
            val card = InlineCommentCard(draft, { null }, true, {}, {}, { null }, {})
            var resizes = 0; card.resized = { resizes++ }
            fit(card, 560)
            val box = descendants(card).filterIsInstance<JTextArea>().single()
            val empty = card.preferredSize.height
            // One paragraph without line breaks: only wrapping makes it tall.
            box.text = "A long paragraph pasted into the comment box. ".repeat(60)
            fit(card, 560)
            val row = box.getFontMetrics(box.font).height
            assertTrue(resizes > 0)
            assertTrue(box.height > row * 15, "box is ${box.height}px")
            assertTrue(box.height >= box.preferredSize.height, "text is cut off")
            save(card, "comment-box-grown")
            box.text = "Short"
            fit(card, 560)
            assertEquals(empty, card.preferredSize.height)
        }
    }

    @Test fun `thread actions are spaced apart and line up with the comment`() {
        SwingUtilities.invokeAndWait {
            val comment = ReviewComment(1, "node", "me", "Please handle the empty case.", "https://example.test", "2026-01-01T00:00:00Z")
            val thread = ReviewThread("t", "Auth.cs", 6, 4, DiffSide.RIGHT, false, false, listOf(comment))
            val view = PublishedReviewThreadCard(thread, LineAnchor("head", "Auth.cs", DiffSide.RIGHT, 4, 6), { "code" }, emptySet(), { Color.WHITE }, {}, {})
            for (busy in listOf(false, true)) {
                view.update(null, busy, false, false, false, null, demo = true)
                fit(view, 640)
                val links = descendants(view).filterIsInstance<com.intellij.ui.components.ActionLink>().filter { it.text in listOf("Analyze", "Fix", "Reply", "Resolve") }
                assertEquals(4, links.size)
                assertEquals(0, links.first().x)
                links.zipWithNext { a, b -> assertTrue(b.x - (a.x + a.width) >= ACTION_GAP) }
                save(view, "thread-actions-${if (busy) "disabled" else "enabled"}")
            }
        }
    }

    @Test fun `outline halves meet at the gutter and close on the outer sides`() {
        fun half(openLeft: Boolean) = BufferedImage(60, 60, BufferedImage.TYPE_INT_ARGB).also { image ->
            val g = image.createGraphics(); paintCommentOutline(g, 60, 10, 50, openLeft); g.dispose()
        }
        fun BufferedImage.painted(x: IntRange, y: Int) = x.any { getRGB(it, y) ushr 24 > 0 }
        val gutter = half(false); val code = half(true)
        assertTrue(gutter.painted(0..3, 30)); assertFalse(gutter.painted(50..59, 30))
        assertFalse(code.painted(0..10, 30)); assertTrue(code.painted(56..59, 30))
        for (image in listOf(gutter, code)) { assertTrue(image.painted(30..30, 10)); assertFalse(image.painted(0..59, 5)); assertFalse(image.painted(0..59, 55)) }
    }
}
