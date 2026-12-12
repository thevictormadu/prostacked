package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Component
import java.awt.Container
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class ReviewSubmissionPanelTest {
    private fun draft(ai: Boolean = false, state: DraftState = DraftState.DRAFT) = ReviewDraft(
        account = "me", repo = "acme/app", pr = 12, kind = DraftKind.INLINE,
        anchor = LineAnchor("head", if (ai) "src/Pricing.kt" else "src/Checkout.kt", DiffSide.RIGHT, 12, 14),
        body = if (ai) "The discount is applied as cents rather than a percentage. Please calculate it against the subtotal." else "Please validate the quantity before creating the order.",
        aiGenerated = ai, state = state)

    @Test fun `AI drafts require selection while human and previously accepted comments are included`() {
        assertTrue(reviewIncludedByDefault(draft()))
        assertFalse(reviewIncludedByDefault(draft(ai = true)))
        assertTrue(reviewIncludedByDefault(draft(ai = true, state = DraftState.READY)))
        assertFalse(reviewIncludedByDefault(draft(state = DraftState.PUBLISHED)))
        val excerpt = reviewExcerpt("First line\n\nSecond line <!-- secret marker --> " + "x".repeat(300))
        assertTrue(excerpt.length <= 155); assertFalse(excerpt.contains("marker")); assertFalse(excerpt.contains('\n'))
    }
    @Test fun `flyout submits only selected comments and links open the correct draft`() {
        SwingUtilities.invokeAndWait {
            val human = draft(); val ai = draft(true)
            var saved: ReviewSubmissionChoice? = null; var submitted: ReviewSubmissionChoice? = null
            var opened: ReviewDraft? = null
            val panel = ReviewSubmissionPanel(listOf(human, ai), ReviewSubmissionChoice(setOf(human.id), "", "COMMENT"), false,
                { opened = it }, { saved = it }, { submitted = it; null }, {})
            val checks = children(panel).filterIsInstance<JCheckBox>()
            assertTrue(checks[0].isSelected); assertFalse(checks[1].isSelected)
            panel.submitButton.doClick(); assertEquals(setOf(human.id), submitted!!.ids)
            checks[1].doClick()
            panel.summary.text = "Please address the pricing calculation."
            children(panel).filterIsInstance<JRadioButton>().single { it.text == "Request changes" }.doClick()
            panel.submitButton.doClick()
            assertEquals(setOf(human.id, ai.id), submitted!!.ids)
            assertEquals("REQUEST_CHANGES", submitted!!.event)
            assertEquals(panel.summary.text, saved!!.summary)
            children(panel).filterIsInstance<ActionLink>().last().doClick()
            assertEquals(ai, opened)
            // The same selection and summary can be restored after visiting a file.
            val reopened = ReviewSubmissionPanel(listOf(human, ai), saved!!, false, {}, {}, { null }, {})
            assertEquals(panel.summary.text, reopened.summary.text)
            assertTrue(children(reopened).filterIsInstance<JCheckBox>().all { it.isSelected })
            render(panel)
        }
    }
    @Test fun `empty review and own PR outcomes are guarded and submission errors stay in the flyout`() {
        SwingUtilities.invokeAndWait {
            var calls = 0
            val panel = ReviewSubmissionPanel(emptyList(), ReviewSubmissionChoice(emptySet(), "", "COMMENT"), true,
                {}, {}, { calls++; "Connection changed. Reopen this review." }, {})
            assertFalse(panel.submitButton.isEnabled)
            val outcomes = children(panel).filterIsInstance<JRadioButton>()
            assertTrue(outcomes.single { it.text == "Comment" }.isEnabled)
            assertFalse(outcomes.single { it.text == "Approve" }.isEnabled)
            assertFalse(outcomes.single { it.text == "Request changes" }.isEnabled)
            panel.summary.text = "A review summary"
            panel.submitButton.doClick()
            assertEquals(1, calls)
            assertTrue(children(panel).filterIsInstance<JTextArea>().any { it.isVisible && it.text == "Connection changed. Reopen this review." })
        }
    }
    @Test fun `request changes requires a summary before submission`() {
        SwingUtilities.invokeAndWait {
            var submitted = false
            val panel = ReviewSubmissionPanel(emptyList(), ReviewSubmissionChoice(emptySet(), "", "COMMENT"), false,
                {}, {}, { submitted = true; null }, {})
            children(panel).filterIsInstance<JRadioButton>().single { it.text == "Request changes" }.doClick()
            panel.submitButton.doClick(); assertFalse(submitted)
            panel.summary.text = "Please address these issues."
            panel.submitButton.doClick(); assertTrue(submitted)
        }
    }
    private fun children(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) children(it) else emptyList() }
    private fun render(panel: JComponent) {
        panel.size = panel.preferredSize
        fun layout(root: Container) { root.doLayout(); root.components.filterIsInstance<Container>().forEach(::layout) }
        repeat(3) { layout(panel) }
        val image = BufferedImage(panel.width, panel.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics(); panel.paint(graphics); graphics.dispose()
        val path = Path.of("build/reports/ui/submit-review.png"); Files.createDirectories(path.parent)
        ImageIO.write(image, "png", path.toFile())
    }
}
