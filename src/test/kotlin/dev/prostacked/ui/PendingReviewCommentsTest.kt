package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import javax.swing.*
import java.awt.Component
import java.awt.Container
import kotlin.test.*

class PendingReviewCommentsTest {
    private val snapshot = DemoData.snapshot(DemoData.state(Path.of("/tmp/demo")).pulls.first())
    private fun draft(id: String, kind: DraftKind = DraftKind.INLINE) = ReviewDraft(
        id = id, account = "you", repo = "demo/acme", pr = snapshot.pr.number, kind = kind, body = "Feedback",
        anchor = if (kind == DraftKind.INLINE) LineAnchor(snapshot.pr.headSha, snapshot.files.first().path, DiffSide.RIGHT, 1, 1) else null)

    @Test fun `count distinguishes current comments from older drafts and review summary`() {
        val current = draft("current")
        val old = (1..3).map { draft("old$it").copy(anchor = current.anchor!!.copy(commit = "old"), state = DraftState.NEEDS_RECHECK) }
        val reply = draft("reply", DraftKind.REPLY).copy(threadId = snapshot.threads.first().id, replyTo = snapshot.threads.first().comments.first().id)
        val items = old + listOf(current, reply, draft("general", DraftKind.GENERAL), draft("summary", DraftKind.REVIEW),
            draft("published").copy(state = DraftState.PUBLISHED), draft("other").copy(pr = 999), current)
        val count = pendingReviewComments(snapshot, items)
        assertEquals(PendingReviewComments(3, 3, 1, 1), count)
        assertEquals("3 · 3 to recheck", count.text)
        assertContains(count.description, "1 in the PR discussion")
        assertTrue(needsReviewRecheck(draft("detached", DraftKind.REPLY), snapshot))
        assertTrue(needsReviewRecheck(current.copy(anchor = current.anchor!!.copy(commit = "older")), snapshot))
    }

    @Test fun `outdated drafts stay visible in preview but cannot be accidentally submitted`() {
        SwingUtilities.invokeAndWait {
            val old = draft("old").copy(state = DraftState.NEEDS_RECHECK)
            assertFalse(reviewIncludedByDefault(old))
            val view = ReviewSubmissionPanel(listOf(old), ReviewSubmissionChoice(setOf(old.id), "", "COMMENT"), false, {}, {}, { null }, {})
            fun children(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) children(it) else emptyList() }
            val check = children(view).filterIsInstance<JCheckBox>().single()
            assertFalse(check.isSelected); assertFalse(check.isEnabled)
            assertTrue(children(view).filterIsInstance<JLabel>().any { it.text?.contains("Needs recheck") == true })
            assertFalse(view.submitButton.isEnabled)
        }
    }
}
