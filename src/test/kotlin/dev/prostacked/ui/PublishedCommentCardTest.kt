package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Component
import java.awt.Container
import javax.swing.*
import kotlin.test.*

class PublishedCommentCardTest {
    private val comment = ReviewComment(1, "node", "me", "Original\n\n<!-- prostacked:local-id -->", "", "", viewerCanUpdate = true, viewerCanDelete = true)
    private fun card(account: String = "me", value: ReviewComment = comment, change: PublishedCommentChange) = PublishedReviewCommentCard(
        value, LineAnchor("head", "a.kt", DiffSide.RIGHT, 1, 1), "code", false, emptyList(), { Color.WHITE }, account, change)
    private fun children(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) children(it) else emptyList() }
    private fun click(view: Container, text: String) = children(view).filterIsInstance<JButton>().single { it.text == text }.doClick()
    @Test fun `editing preserves text on failure and updates the published card on success`() {
        SwingUtilities.invokeAndWait {
            var completion: ((Result<ReviewComment?>) -> Unit)? = null
            var sent = ""
            val view = card { _, body, done -> sent = body!!; completion = done }
            click(view, "Edit")
            val editor = children(view).filterIsInstance<JTextArea>().single { it.isEditable }
            assertEquals("Original", editor.text)
            assertTrue(editor.insets.left >= 10 && editor.insets.top >= 8)
            val close = children(view).filterIsInstance<JButton>().single { it.toolTipText == "Cancel editing" }
            assertEquals(close.preferredSize.width, close.preferredSize.height)
            assertFalse(close.isContentAreaFilled)
            assertFalse(close.isBorderPainted)
            editor.text = "Updated suggestion"
            click(view, "Save changes"); assertEquals("Updated suggestion", sent)
            assertFalse(children(view).filterIsInstance<JButton>().single { it.text == "Saving…" }.isEnabled)
            view.updateActions(emptyList(), false); view.updateActions(emptyList(), true)
            completion!!(Result.failure(IllegalStateException("Permission denied")))
            assertEquals("Updated suggestion", editor.text)
            assertTrue(children(view).filterIsInstance<JTextArea>().any { it.text == "Permission denied" })
            click(view, "Save changes"); completion!!(Result.success(comment.copy(body = sent)))
            assertTrue(children(view).filterIsInstance<JEditorPane>().any { it.text.contains("Updated suggestion") })
        }
    }
    @Test fun `delete requires confirmation and cancel leaves comment intact`() {
        SwingUtilities.invokeAndWait {
            var calls = 0
            val view = card { _, body, done -> assertNull(body); calls++; done(Result.success(null)) }
            val popup = TestCommentConfirmation(); view.confirmation = popup.show
            click(view, "Delete"); assertEquals(0, calls); assertNotNull(popup.panel)
            assertFalse(children(view).filterIsInstance<JButton>().any { it.text == "Cancel" })
            popup.click("Cancel"); assertEquals(0, calls); assertTrue(view.isVisible)
            click(view, "Delete"); popup.click("Delete"); assertEquals(1, calls); assertFalse(view.isVisible)
        }
    }
    @Test fun `other authors and denied permissions have no edit or delete controls`() {
        SwingUtilities.invokeAndWait {
            listOf(card("other") { _, _, _ -> fail() }, card(value = comment.copy(viewerCanDelete = false, viewerCanUpdate = false)) { _, _, _ -> fail() }).forEach { view ->
                assertFalse(children(view).filterIsInstance<JButton>().any { it.text in setOf("Edit", "Delete") })
            }
        }
    }
}
