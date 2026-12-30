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
            assertTrue(children(view).filterIsInstance<JEditorPane>().any { it.text.contains("Pricing.kt:6") })
            assertTrue(children(view).filterIsInstance<JLabel>().any { it.text == "Changes are local and uncommitted." })
            view.setSize(620, 380)
            fun layout(root: Container) { root.doLayout(); root.components.filterIsInstance<Container>().forEach(::layout) }
            repeat(3) { layout(view) }
            val image = BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics(); view.paint(graphics); graphics.dispose()
            val path = Path.of("build/reports/ui/feedback-actions.png"); Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
        }
    }
    @Test fun `an assessment from another layer links to that layer`() {
        SwingUtilities.invokeAndWait {
            var opened = 0
            val thread = ReviewThread("thread", "Pricing.kt", 6, null, DiffSide.RIGHT, false, false,
                listOf(ReviewComment(1, "c", "reviewer", "Can customer be null here?", "2026-12-10T10:00:00Z", "")))
            val view = PublishedReviewThreadCard(thread, LineAnchor("head", "Pricing.kt", DiffSide.RIGHT, 6, 6), { "code" }, emptySet(), { Color.WHITE }, {}, {}, openLayer = { opened++ })
            val finding = StackFinding("feature/checkout-guard", 143, "Pricing.kt", 6, above = true, fixed = true)
            view.update(Assessment(thread.id, "Fixed in a layer above", "The null check is added before the discount is read.", listOf("Pricing.kt:6"), layer = finding),
                false, false, false, false, null)
            children(view).filterIsInstance<AbstractButton>().single { it.text == "Open PR #143" }.doClick()
            assertEquals(1, opened)
            view.setSize(620, 400)
            fun layout(root: Container) { root.doLayout(); root.components.filterIsInstance<Container>().forEach(::layout) }
            repeat(3) { layout(view) }
            val image = BufferedImage(1240, 800, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics().apply { scale(2.0, 2.0) }; view.paint(graphics); graphics.dispose()
            val path = Path.of("build/reports/ui/stack-assessment.png"); Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
        }
    }
    @Test fun `fix banner follows the session without rebuilding the card`() {
        SwingUtilities.invokeAndWait {
            val calls = mutableListOf<String>()
            val thread = ReviewThread("thread", "a.kt", 1, null, DiffSide.RIGHT, false, false,
                listOf(ReviewComment(1, "comment", "reviewer", "This subtracts cents instead of applying the percentage.", "", "")))
            val view = PublishedReviewThreadCard(thread, LineAnchor("head", "a.kt", DiffSide.RIGHT, 1, 1), { "code" }, emptySet(), { Color.WHITE }, {}, {},
                openTerminal = { calls.add("terminal") }, viewFixSummary = { calls.add("summary") })
            fun banner() = children(view).filterIsInstance<FixSessionBanner>().single()
            fun text() = children(banner()).filterIsInstance<JLabel>().first().text
            fun fits() = children(banner()).filterIsInstance<JLabel>().first().let { assertTrue(it.width >= it.preferredSize.width, "\"${it.text}\" is cut off") }
            fun link(name: String) = children(banner()).filterIsInstance<AbstractButton>().single { it.text == name && it.isVisible }
            fun hidden(name: String) = children(banner()).filterIsInstance<AbstractButton>().none { it.text == name && it.isVisible }
            fun show(fixing: Boolean, state: FixBannerState) = view.update(null, false, false, false, fixing, null, fix = state)
            fun shot(name: String) {
                view.setSize(620, 170)
                fun layout(root: Container) { root.doLayout(); root.components.filterIsInstance<Container>().forEach(::layout) }
                repeat(3) { layout(view) }; fits()
                val image = BufferedImage(1240, 340, BufferedImage.TYPE_INT_RGB)
                val graphics = image.createGraphics().apply { scale(2.0, 2.0) }; view.paint(graphics); graphics.dispose()
                val path = Path.of("build/reports/ui/fix-banner-$name.png"); Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
            }
            assertFalse(banner().isVisible)
            show(true, FixBannerState(AiProvider.COPILOT, terminal = true))
            assertEquals("Copilot is fixing this in the terminal", text()); shot("working")
            val before = view.components.toList()
            show(true, FixBannerState(AiProvider.COPILOT, waiting = true, terminal = true))
            assertEquals("Action needed: Copilot may be waiting for you", text()); shot("waiting")
            assertEquals(before, view.components.toList(), "A reply being written must keep its focus")
            assertEquals(ProStackedColors.actionNeededBackground, banner().background)
            assertEquals(1, view.components.indexOf(banner()), "The banner belongs right under the comment")
            link("Open terminal").doClick()
            assertTrue(hidden("View fix summary"))
            show(false, FixBannerState(status = "AI fix finished. Review and test it.", outcome = "completed", terminal = true, summary = true))
            assertEquals("AI fix finished. Review and test it.", text()); shot("done")
            link("View fix summary").doClick()
            assertEquals(listOf("terminal", "summary"), calls)
            show(false, FixBannerState(status = "AI session ended.", outcome = "closed"))
            assertTrue(hidden("Open terminal"))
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
