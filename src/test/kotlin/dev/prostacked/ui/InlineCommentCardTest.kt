package dev.prostacked.ui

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

class InlineCommentCardTest {
    private fun draft() = ReviewDraft(account = "me", repo = "acme/app", pr = 7, kind = DraftKind.INLINE,
        anchor = LineAnchor("head", "Auth.cs", DiffSide.RIGHT, 4, 6), body = "")

    @Test fun `inline editor saves a pending range comment and publishes only after popup confirmation`() {
        SwingUtilities.invokeAndWait {
            val saves = mutableListOf<ReviewDraft>(); val published = mutableListOf<String>()
            val code = "    first();\n    second();\n    third();"
            val card = InlineCommentCard(draft(), { code }, true, saves::add, {}, { published.add(it.id); null }, {})
            button(card, "Suggest a change").doClick()
            val text = descendants(card).filterIsInstance<JTextArea>().single()
            assertEquals(suggestionMarkdown(code) + "\n", text.text)
            text.text = "Please use the validated input.\n\n" + suggestionMarkdown("    first(validated);\n    second();\n    third();") + "\n\nThis also handles empty input."
            button(card, "Save draft").doClick()
            assertEquals(DraftState.DRAFT, saves.single().state)
            assertEquals(4, saves.single().anchor?.startLine)
            assertEquals(6, saves.single().anchor?.endLine)
            assertTrue(descendants(card).filterIsInstance<JLabel>().any { it.text == "Pending" })
            assertFalse(descendants(card).any { it is JTextArea })
            val popup = TestCommentConfirmation(); card.confirmation = popup.show
            button(card, "Publish").doClick()
            assertTrue(published.isEmpty())
            assertNotNull(popup.panel)
            popup.click("Cancel")
            assertTrue(published.isEmpty())
            button(card, "Publish").doClick()
            popup.click("Publish comment")
            assertEquals(listOf(saves.single().id), published)
            assertTrue(descendants(card).filterIsInstance<JLabel>().any { it.text == "Publishing…" })
            assertFalse(button(card, "Publishing…").isEnabled)
            assertNotNull(button(card, "Publishing…").icon)
            card.update(saves.single().copy(state = DraftState.FAILED, error = "Connection lost"), true, true)
            assertTrue(button(card, "Publish").isEnabled)
            assertNull(button(card, "Publish").icon)
            render(card, "inline-pending-comment")
        }
    }

    @Test fun `ordinary updates preserve editing text and cancel restores the saved comment`() {
        SwingUtilities.invokeAndWait {
            val saved = draft().copy(body = "Saved comment")
            val writes = mutableListOf<ReviewDraft>()
            val card = InlineCommentCard(saved, { "    code();" }, false, writes::add, {}, { null }, {})
            button(card, "Edit").doClick()
            val text = descendants(card).filterIsInstance<JTextArea>().single()
            text.text = "Still typing"
            card.update(saved, false, false)
            card.update(saved, true, true)
            assertEquals("Still typing", text.text)
            render(card, "inline-comment-editor")
            closeEditor(card).doClick()
            assertTrue(writes.isEmpty())
            button(card, "Edit").doClick()
            assertEquals("Saved comment", descendants(card).filterIsInstance<JTextArea>().single().text)
        }
    }

    @Test fun `delete confirmation and cancelling a new composer do not publish`() {
        SwingUtilities.invokeAndWait {
            var removed = 0; var cancelled = 0
            val saved = draft().copy(body = "Pending")
            val card = InlineCommentCard(saved, { null }, false, {}, { removed++ }, { error("Must not publish") }, {})
            val popup = TestCommentConfirmation(); card.confirmation = popup.show
            button(card, "Delete").doClick()
            assertEquals(0, removed); assertNotNull(popup.panel)
            popup.click("Cancel"); assertEquals(0, removed)
            button(card, "Delete").doClick(); popup.click("Delete")
            assertEquals(1, removed)
            val fresh = InlineCommentCard(draft(), { null }, true, { error("Must not save") }, {}, { null }, { cancelled++ })
            assertFalse(button(fresh, "Suggest a change").isVisible, "Suggestions are hidden where no code can be suggested")
            assertFalse(button(fresh, "Save draft").isEnabled)
            closeEditor(fresh).doClick()
            assertEquals(1, cancelled)
        }
    }
    @Test fun `general PR comment uses the inline composer without code suggestions and stays unpublished after saving`() {
        SwingUtilities.invokeAndWait {
            val saves = mutableListOf<ReviewDraft>(); val published = mutableListOf<String>()
            val general = draft().copy(kind = DraftKind.GENERAL, anchor = null)
            val card = InlineCommentCard(general, { null }, true, saves::add, {}, { published.add(it.id); null }, {})
            assertFalse(descendants(card).filterIsInstance<AbstractButton>().any { it.text == "Suggest a change" && it.isVisible })
            val text = descendants(card).filterIsInstance<JTextArea>().single()
            text.text = "This PR is ready for another review."
            card.update(general, false, false)
            card.update(general, true, true)
            assertEquals("This PR is ready for another review.", text.text)
            button(card, "Save draft").doClick()
            assertEquals(DraftKind.GENERAL, saves.single().kind)
            assertNull(saves.single().anchor)
            assertEquals(DraftState.DRAFT, saves.single().state)
            assertTrue(published.isEmpty())
            val popup = TestCommentConfirmation(); card.confirmation = popup.show
            button(card, "Publish").doClick()
            popup.click("Publish comment")
            assertEquals(listOf(general.id), published)

            val pr = DemoData.state(Path.of("/demo")).pulls.first()
            val content = JPanel(java.awt.BorderLayout()).apply {
                add(buttonForPreview(), java.awt.BorderLayout.NORTH)
                add(InlineCommentCard(general, { null }, true, {}, {}, { null }, {}))
            }
            val page = reviewActivityPage(DemoData.snapshot(pr), content) {} as JScrollPane
            render(page.viewport.view as JPanel, "summary-activity")
            for (dark in listOf(false, true)) {
                render(CommentConfirmationPrompt("This removes the unpublished comment from your local drafts.", "Delete",
                    java.awt.Color(if (dark) 0x242628 else 0xF6F6F6), {}, {}), "delete-prompt-${if (dark) "dark" else "light"}")
            }
        }
    }
    @Test fun `composer header names the target lines and the footer shows the keyboard hint`() {
        SwingUtilities.invokeAndWait {
            val card = InlineCommentCard(draft(), { "code" }, true, {}, {}, { null }, {})
            val labels = descendants(card).filterIsInstance<JLabel>().map { it.text }
            assertTrue("Comment on ${ReviewCommentCard.location(draft().anchor!!)}" in labels)
            assertTrue(labels.any { it.endsWith("Save · Esc Cancel") })
            assertEquals("Saved comments stay Pending until you publish.", button(card, "Save draft").toolTipText)
            val base = draft().copy(anchor = LineAnchor("base", "Auth.cs", DiffSide.LEFT, 4, 4))
            assertTrue(descendants(InlineCommentCard(base, { null }, true, {}, {}, { null }, {})).filterIsInstance<JLabel>().any { it.text.endsWith("(base)") })
        }
    }
    @Test fun `saved draft header is one line with a tinted pending pill and can be reopened for editing`() {
        SwingUtilities.invokeAndWait {
            val saved = draft().copy(body = "good")
            val card = InlineCommentCard(saved, { "code" }, false, {}, {}, { null }, {})
            val pending = descendants(card).filterIsInstance<JLabel>().single { it.text == "Pending" }
            val location = descendants(card).filterIsInstance<JLabel>().single { it.text == ReviewCommentCard.location(saved.anchor!!) }
            assertSame(pending.parent, location.parent, "Status and location share the header row")
            assertNotEquals(ProStackedColors.neutralBackground.rgb, pending.background.rgb)
            card.startEditing()
            assertTrue(descendants(card).filterIsInstance<JLabel>().any { it.text == "Edit comment" })
        }
    }
    private fun buttonForPreview() = commentCardButton("Add comment")
    private fun button(root: Container, text: String) = descendants(root).filterIsInstance<AbstractButton>().first { it.text == text }
    private fun closeEditor(root: Container) = descendants(root).filterIsInstance<com.intellij.ui.InplaceButton>().first { it.accessibleContext.accessibleName == "Cancel editing" }
    private fun descendants(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
    private fun render(card: JPanel, name: String) {
        card.setSize(640, 240)
        fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
        layout(card)
        card.setSize(640, card.preferredSize.height.coerceAtLeast(160)); layout(card)
        val image = BufferedImage(card.width, card.height, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics(); card.paint(g); g.dispose()
        val output = Path.of("build/reports/ui/$name.png"); Files.createDirectories(output.parent)
        ImageIO.write(image, "png", output.toFile())
    }
}
