package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Component
import java.awt.Container
import java.nio.file.Path
import javax.swing.*
import kotlin.test.*

class ReviewSubmissionDeletionTest {
    @TempDir lateinit var directory: Path
    private fun draft(id: String, state: DraftState = DraftState.DRAFT) = ReviewDraft(
        id = id, account = "me", repo = "owner/repo", pr = 3, kind = DraftKind.INLINE,
        body = "Comment $id", anchor = LineAnchor("old", "file.kt", DiffSide.RIGHT, 2, 4), state = state)
    private fun children(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) children(it) else emptyList() }
    private fun deletes(view: Container) = children(view).filterIsInstance<JButton>().filter { it.text == "Delete" }

    @Test fun `old drafts can be deleted without selecting them and deletion survives reopening`() {
        SwingUtilities.invokeAndWait {
            val store = ReviewStore(directory)
            val old = draft("outdated", DraftState.NEEDS_RECHECK)
            val current = draft("current")
            store.save(old); store.save(current)
            fun saved() = store.list("me", "owner/repo", 3)
            var remembered = ReviewSubmissionChoice(setOf(current.id), "My summary", "COMMENT")
            val view = ReviewSubmissionPanel(saved(), remembered, false, {}, { remembered = it }, { null }, {},
                deleteDraft = { store.remove(it); null })
            val popup = TestCommentConfirmation(); view.confirmation = popup.show
            val checks = children(view).filterIsInstance<JCheckBox>()
            assertFalse(checks.first().isEnabled)
            assertEquals(2, deletes(view).size)
            deletes(view).first().doClick(); assertEquals(2, saved().size)
            popup.click("Cancel"); assertEquals(2, saved().size)
            deletes(view).first().doClick(); popup.click("Delete")
            assertEquals(listOf(current), saved())
            assertEquals(1, deletes(view).size)
            assertEquals("My summary", view.summary.text)
            assertEquals(setOf(current.id), remembered.ids)
            assertEquals("Submit review · 1", view.submitButton.text)
            val reopened = ReviewSubmissionPanel(saved(), remembered, false, {}, {}, { null }, {}, deleteDraft = { null })
            assertEquals(1, deletes(reopened).size)
            deletes(view).single().doClick(); popup.click("Delete")
            assertTrue(saved().isEmpty()); assertTrue(remembered.ids.isEmpty())
            assertEquals("My summary", view.summary.text)
            assertTrue(children(view).filterIsInstance<JLabel>().any { it.isVisible && it.text?.startsWith("No pending comments") == true })
            view.summary.text = ""
            assertFalse(view.submitButton.isEnabled)
        }
    }

    @Test fun `failed deletion keeps draft selection and summary and shows the error`() {
        SwingUtilities.invokeAndWait {
            val value = draft("current")
            val view = ReviewSubmissionPanel(listOf(value), ReviewSubmissionChoice(setOf(value.id), "Summary", "COMMENT"), false,
                {}, {}, { null }, {}, deleteDraft = { "Draft changed. Reopen the preview." })
            val popup = TestCommentConfirmation(); view.confirmation = popup.show
            deletes(view).single().doClick(); popup.click("Delete")
            assertEquals(1, deletes(view).size)
            assertTrue(children(view).filterIsInstance<JCheckBox>().single().isSelected)
            assertEquals("Summary", view.summary.text)
            assertTrue(children(view).filterIsInstance<JTextArea>().any { it.isVisible && it.text.contains("Draft changed") })
        }
    }

    @Test fun `published and in flight comments cannot be deleted from local draft preview`() {
        SwingUtilities.invokeAndWait {
            val view = ReviewSubmissionPanel(listOf(draft("sent", DraftState.PUBLISHED), draft("sending", DraftState.PUBLISHING)),
                ReviewSubmissionChoice(emptySet(), "", "COMMENT"), false, {}, {}, { null }, {}, deleteDraft = { fail("Must not delete") })
            assertTrue(deletes(view).isEmpty())
        }
    }
}
