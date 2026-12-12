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

class ReviewCommentCardTest {
    private val anchor = LineAnchor("head", "Auth.cs", DiffSide.RIGHT, 4, 6)
    private fun draft() = ReviewDraft(account = "me", repo = "acme/app", pr = 7, kind = DraftKind.INLINE,
        anchor = anchor, body = "Check this input", aiGenerated = true)
    private fun comment(body: String) = ReviewComment(9, "comment9", "me", body, "", "2026-12-12T12:00:00Z")

    @Test fun `AI origin survives editing and publication and requires matching local evidence`() {
        val edited = draft().edit("Updated by a human").ready().copy(state = DraftState.PUBLISHED)
        assertTrue(edited.aiGenerated)
        assertTrue(hasKnownAiOrigin(comment(edited.publishedBody), listOf(edited)))
        assertFalse(hasKnownAiOrigin(comment(edited.body), listOf(edited)))
        assertFalse(hasKnownAiOrigin(comment(edited.publishedBody).copy(author = "someone-else"), listOf(edited)))
        assertFalse(hasKnownAiOrigin(comment(edited.publishedBody), listOf(edited.copy(aiGenerated = false))))
    }

    @Test fun `manual AI and published cards share surface while origin and pending stay distinct`() {
        SwingUtilities.invokeAndWait {
            val ai = draft()
            fun card(value: ReviewDraft) = InlineCommentCard(value, { "code" }, false, {}, {}, { null }, {}, { Color.WHITE })
            val aiCard = card(ai)
            val manualCard = card(ai.copy(aiGenerated = false))
            val published = PublishedReviewCommentCard(comment(ai.publishedBody), anchor, "code", true, emptyList(), editorBackground = { Color.WHITE })
            assertEquals(manualCard.background.rgb, aiCard.background.rgb)
            assertEquals(aiCard.background.rgb, published.background.rgb)
            assertTrue(labels(aiCard).containsAll(listOf("AI-generated", "Pending")))
            assertFalse("AI-generated" in labels(manualCard))
            assertTrue("AI-generated" in labels(published))
            assertFalse("Pending" in labels(published))
            render(aiCard, "ai-pending-comment")
            render(published, "ai-published-comment")
            descendants(aiCard).filterIsInstance<JButton>().first { it.text == "Edit" }.doClick()
            assertTrue("AI-generated" in labels(aiCard))
        }
    }

    @Test fun `resolved thread expands shared published cards without a remote mutation`() {
        SwingUtilities.invokeAndWait {
            var replies = 0; var analyses = 0
            val thread = ReviewThread("thread", "Auth.cs", 6, 4, DiffSide.RIGHT, true, false, listOf(comment("Resolved comment")))
            val view = PublishedReviewThreadCard(thread, anchor, { "code" }, emptySet(), { Color.WHITE }, { replies++ }, { analyses++ })
            assertTrue("Resolved" in labels(view))
            assertFalse(descendants(view).any { it is PublishedReviewCommentCard })
            descendants(view).filterIsInstance<JButton>().first { it.text == "Expand" }.doClick()
            assertTrue(descendants(view).any { it is PublishedReviewCommentCard })
            descendants(view).filterIsInstance<JButton>().first { it.text == "Collapse resolved thread" }.doClick()
            assertFalse(descendants(view).any { it is PublishedReviewCommentCard })
            assertEquals(0, replies); assertEquals(0, analyses)
        }
    }

    @Test fun `only supplied Copilot severity produces a read only badge`() {
        SwingUtilities.invokeAndWait {
            val copilot = comment("Check the null input").copy(author = "copilot-pull-request-reviewer[bot]",
                isCopilotReview = true, copilotSeverity = CopilotSeverity.HIGH)
            fun card(c: ReviewComment) = PublishedReviewCommentCard(c, anchor, "code", false, emptyList(), editorBackground = { Color.WHITE })
            val rated = card(copilot)
            assertTrue("High" in labels(rated))
            assertTrue("AI-generated" in labels(rated))
            assertFalse(descendants(rated).any { it is JComboBox<*> })
            assertFalse("High" in labels(card(copilot.copy(isCopilotReview = false))))
            assertFalse("High" in labels(card(copilot.copy(copilotSeverity = null))))
            render(rated, "copilot-comment-severity")
        }
    }
    private fun descendants(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
    private fun labels(root: Container) = descendants(root).filterIsInstance<JLabel>().map { it.text }
    private fun render(card: JPanel, name: String) {
        card.setSize(520, 200)
        fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
        layout(card)
        card.setSize(520, card.preferredSize.height.coerceAtLeast(100)); layout(card)
        val image = BufferedImage(card.width, card.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics(); card.paint(graphics); graphics.dispose()
        val path = Path.of("build/reports/ui/$name.png"); Files.createDirectories(path.parent)
        ImageIO.write(image, "png", path.toFile())
    }
}
