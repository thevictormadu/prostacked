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

    @Test fun `thread actions are native links that preserve callbacks and busy states`() {
        SwingUtilities.invokeAndWait {
            val calls = mutableListOf<String>()
            val thread = ReviewThread("thread", "Auth.cs", 6, 4, DiffSide.RIGHT, false, false, listOf(comment("Feedback")))
            val view = PublishedReviewThreadCard(thread, anchor, { "code" }, emptySet(), { Color.WHITE },
                { calls.add("Reply") }, { calls.add("Analyze") }, { calls.add("Fix") }, { calls.add("Resolve") },
                generateReply = { calls.add("Generate reply") })
            view.update(null, false, false, false, false, null, demo = true)
            fun actions() = descendants(view).filterIsInstance<com.intellij.ui.components.ActionLink>()
                .filter { it.text in listOf("Analyze", "Analyzing…", "Fix", "Opening terminal…", "Reply", "Resolve") }
            val idle = actions()
            assertEquals(listOf("Analyze", "Fix", "Reply", "Resolve"), idle.map { it.text })
            idle.forEach {
                it.doClick()
            }
            assertEquals(listOf("Analyze", "Fix", "Reply", "Resolve"), calls)
            idle.take(2).forEach { assertNotNull(it.icon) }
            idle.drop(2).forEach { assertNull(it.icon) }
            view.update(null, true, false, true, true, null, demo = true)
            val busy = actions()
            assertTrue(busy.all { !it.isEnabled })
            busy.take(2).forEach { assertSame(it.icon, it.disabledIcon) }
            busy.forEach { it.doClick() }
            assertEquals(4, calls.size)
            view.update(null, false, true, false, false, null, demo = true)
            assertTrue(actions().all { !it.isEnabled })
            actions().take(2).forEach { assertNotSame(it.icon, it.disabledIcon) }
            val assessment = Assessment(thread.id, "Already addressed", "Fixed in published code", listOf("Auth.cs:6"))
            view.update(assessment, false, false, false, false, null)
            val generate = descendants(view).filterIsInstance<AiActionButton>().single { it.text == "Generate reply" }
            generate.doClick()
            assertEquals("Generate reply", calls.last())
            view.update(assessment, true, false, false, false, null, generatingReply = true)
            val generating = descendants(view).filterIsInstance<AiActionButton>().single { it.text == "Generating reply…" }
            assertFalse(generating.isEnabled)
            assertSame(generating.icon, generating.disabledIcon)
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

    @Test fun `thread nests published and draft replies while preserving an open reply editor`() {
        SwingUtilities.invokeAndWait {
            val root = comment("Original feedback")
            val reply = comment("Human reply").copy(id = 10)
            val aiReply = comment("AI reply").copy(id = 11)
            val thread = ReviewThread("thread", "Auth.cs", 6, 4, DiffSide.RIGHT, false, false, listOf(root, reply, aiReply))
            val view = PublishedReviewThreadCard(thread, anchor, { "code" }, setOf(aiReply.id), { Color.WHITE }, {}, {})
            val published = descendants(view).filterIsInstance<PublishedReviewCommentCard>()
            assertEquals(3, published.size)
            assertSame(view, published.first().parent)
            published.drop(1).forEach {
                assertTrue(it.parent.insets.left > 0, "Replies must have a real indentation container")
                assertTrue(it.parent.insets.top >= 10, "Replies need separation below the parent action row")
                assertSame(view, it.parent.parent)
            }
            val draft = draft().copy(kind = DraftKind.REPLY, anchor = null, threadId = thread.id, body = "")
            val composer = InlineCommentCard(draft, { "code" }, true, {}, {}, { null }, {})
            view.setDraftReplies(listOf(composer))
            val editor = descendants(composer).filterIsInstance<JTextArea>().single()
            editor.text = "Reply still being written"
            assertTrue(SwingUtilities.isDescendingFrom(composer, view))
            assertTrue(composer.parent.insets.left > 0)
            view.update(Assessment(thread.id, "Valid", "Assessment", emptyList()), false, false, false, false, null)
            assertTrue(SwingUtilities.isDescendingFrom(composer, view))
            assertSame(editor, descendants(composer).filterIsInstance<JTextArea>().single())
            assertEquals("Reply still being written", editor.text)
            render(view, "nested-review-thread")
            view.setDraftReplies(emptyList())
            assertFalse(SwingUtilities.isDescendingFrom(composer, view))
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
    @Test fun `published suggestion offers the exact replacement and shows compact diff`() {
        SwingUtilities.invokeAndWait {
            val original = "    def test_checkout_total(self):\n        checkout = Checkout()\n        self.assertEqual(2000, checkout.total)"
            val replacement = original.replace("checkout =", "check =")
            val published = comment(suggestionMarkdown(replacement))
            val card = PublishedReviewCommentCard(published, anchor, original, false, emptyList(), { Color.WHITE })
            var selected: String? = null
            card.commitSuggestion = { c, old, literal, index ->
                assertEquals(0, index)
                assertEquals(published, c)
                assertEquals(original, old)
                selected = literal
            }
            val reply = JButton("Reply")
            card.updateActions(listOf(reply), true)
            fun button() = descendants(card).filterIsInstance<JButton>().single { it.text == "Commit suggestion…" }
            assertSame(reply.parent, button().parent)
            assertSame(button(), reply.parent.getComponent(0))
            assertFalse(button().isOpaque)
            assertEquals(false, button().getClientProperty("JButton.paintShadow"))
            button().doClick()
            assertEquals(replacement + "\n", selected)
            render(card, "suggestion")
            card.updateActions(emptyList(), false)
            assertFalse(button().isEnabled)
        }
    }
    @Test fun `commit spinner follows only the confirmed suggestion and clears when the task ends`() {
        SwingUtilities.invokeAndWait {
            val published = comment(suggestionMarkdown("first") + "\n\n" + suggestionMarkdown("second"))
            val card = PublishedReviewCommentCard(published, anchor, "old", false, emptyList(), { Color.WHITE })
            var selected: SuggestionKey? = null
            card.commitSuggestion = { c, _, _, index -> selected = SuggestionKey(c.id, index) }
            fun action(label: String) = descendants(card).filterIsInstance<JButton>().single { it.text == label }
            card.updateActions(emptyList(), true)
            action("Commit suggestion 2…").doClick()
            card.updateActions(emptyList(), false, selected)
            val running = action("Committing…")
            assertFalse(running.isEnabled)
            assertNotNull(running.icon)
            assertSame(running.icon, running.disabledIcon)
            assertNull(action("Commit suggestion 1…").icon)
            card.updateActions(emptyList(), true)
            assertTrue(action("Commit suggestion 2…").isEnabled)
            assertNull(action("Commit suggestion 2…").icon)
        }
    }
    @Test fun `published threads skip the published pill, repeat no reply location and hide fix on closed PRs`() {
        SwingUtilities.invokeAndWait {
            val reply = ReviewComment(10, "comment10", "other", "Reply", "", "2026-12-12T12:00:00Z")
            val thread = ReviewThread("thread", "Auth.cs", 6, 4, DiffSide.RIGHT, false, false, listOf(comment("Feedback"), reply))
            val view = PublishedReviewThreadCard(thread, anchor, { "code" }, emptySet(), { Color.WHITE }, {}, {}, {}, {}, prOpen = false)
            val text = descendants(view).filterIsInstance<JLabel>().joinToString("\n") { it.text.orEmpty() }
            assertFalse("Published" in text)
            assertEquals(1, Regex(ReviewCommentCard.location(anchor)).findAll(text).count())
            assertFalse(descendants(view).filterIsInstance<AbstractButton>().any { it.text == "Fix" })
            assertTrue(descendants(view).filterIsInstance<AbstractButton>().any { it.text == "Analyze" })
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
