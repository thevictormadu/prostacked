package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class FeedbackActionsTest {
    @Test fun `published thread exposes four independent actions and inline AI assessment`() {
        SwingUtilities.invokeAndWait {
            val calls = mutableListOf<String>()
            val thread = ReviewThread("thread", "Pricing.kt", 6, null, DiffSide.RIGHT, false, false,
                listOf(ReviewComment(1, "comment", "reviewer", "This subtracts cents instead of applying the percentage discount.", "", "2026-12-12T12:00:00Z")), true, true)
            val view = PublishedReviewThreadCard(thread, LineAnchor("head", thread.path, DiffSide.RIGHT, 6, 6), { "return subtotal - discount" }, emptySet(), { Color.WHITE },
                { calls.add("reply") }, { calls.add("analyze") }, { calls.add("fix") }, { calls.add("resolve") })
            fun links() = children(view).filterIsInstance<AbstractButton>().filter { it.text in listOf("Analyze", "Analyzing…", "Fix", "Fix in terminal…", "Reply", "Resolve") }
            listOf("Analyze", "Fix", "Reply", "Resolve").forEach { label -> links().single { it.text == label }.doClick() }
            assertEquals(listOf("analyze", "fix", "reply", "resolve"), calls)
            assertNotNull(links().single { it.text == "Analyze" }.icon)
            assertNull(links().single { it.text == "Reply" }.icon)
            view.update(null, true, false, true, false, null)
            assertFalse(links().single { it.text == "Analyzing…" }.isEnabled)
            assertTrue(links().all { !it.isEnabled })
            assertTrue(links().all { it.isVisible }, "Disabled actions must remain visible while analyzing")
            assertNotNull(links().single { it.text == "Analyzing…" }.disabledIcon)
            view.update(Assessment(thread.id, "Recommended fix", "The percentage must be applied to the subtotal.", listOf("Pricing.kt:6"), "Thanks, I will correct it."),
                false, false, false, false, "Changes are local and uncommitted.")
            assertTrue(children(view).filterIsInstance<JEditorPane>().any { it.text.contains("Pricing.kt:6") && it.text.contains("local and uncommitted") })
            view.setSize(620, 380)
            fun layout(root: Container) { root.doLayout(); root.components.filterIsInstance<Container>().forEach(::layout) }
            repeat(3) { layout(view) }
            val image = BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics(); view.paint(graphics); graphics.dispose()
            val path = Path.of("build/reports/ui/feedback-actions.png"); Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
        }
    }
    @Test fun `resolve is disabled when permission is absent and offline actions cannot run`() {
        SwingUtilities.invokeAndWait {
            val thread = ReviewThread("thread", "a.kt", 1, null, DiffSide.RIGHT, false, false,
                listOf(ReviewComment(1, "comment", "reviewer", "Feedback", "", "")))
            val view = PublishedReviewThreadCard(thread, LineAnchor("head", "a.kt", DiffSide.RIGHT, 1, 1), { "code" }, emptySet(), { Color.WHITE }, {}, {})
            assertFalse(children(view).filterIsInstance<AbstractButton>().single { it.text == "Resolve" }.isEnabled)
            view.update(null, false, true, false, false, null)
            assertTrue(children(view).filterIsInstance<com.intellij.ui.components.ActionLink>().all { !it.isEnabled })
        }
    }
    @Test fun `AI actions are hidden while AI is off`() {
        SwingUtilities.invokeAndWait {
            val thread = ReviewThread("thread", "a.kt", 1, null, DiffSide.RIGHT, false, false,
                listOf(ReviewComment(1, "comment", "reviewer", "Feedback", "", "")))
            fun labels(ai: Boolean) = children(PublishedReviewThreadCard(thread, LineAnchor("head", "a.kt", DiffSide.RIGHT, 1, 1), { "code" }, emptySet(),
                { Color.WHITE }, {}, {}, aiEnabled = ai).apply { update(null, false, false, false, false, null) })
                .filterIsInstance<AbstractButton>().map { it.text }
            assertTrue(labels(true).any { it.startsWith("Analyze") } && labels(true).any { it.startsWith("Fix") })
            assertFalse(labels(false).any { it.startsWith("Analyze") || it.startsWith("Fix") })
            assertTrue("Reply" in labels(false))
        }
    }
    @Test fun `dismissing an assessment requires confirmation and cancel preserves it`() {
        SwingUtilities.invokeAndWait {
            var dismissed = 0
            val thread = ReviewThread("thread", "a.kt", 1, null, DiffSide.RIGHT, false, false,
                listOf(ReviewComment(1, "comment", "reviewer", "Feedback", "", "")))
            val view = PublishedReviewThreadCard(thread, LineAnchor("head", "a.kt", DiffSide.RIGHT, 1, 1), { "code" }, emptySet(), { Color.WHITE }, {}, {}, dismiss = { dismissed++ })
            view.update(Assessment("thread", "Needs context", "Need more information", emptyList(), "Could you clarify?"), false, false, false, false, null)
            fun click(text: String) = children(view).filterIsInstance<JButton>().single { it.text == text }.doClick()
            val popup = TestCommentConfirmation(); view.confirmation = popup.show
            click("Dismiss"); assertEquals(0, dismissed)
            assertContains(popup.text(), "drafted reply and local code changes will be kept")
            popup.click("Cancel"); assertEquals(0, dismissed); assertNull(popup.panel)
            assertFalse(children(view).filterIsInstance<JButton>().any { it.text == "Cancel" })
            click("Dismiss"); popup.click("Dismiss"); assertEquals(1, dismissed)
        }
    }
    private fun children(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) children(it) else emptyList() }
}
