package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import javax.swing.SwingUtilities
import kotlin.test.*

class AiReviewPresentationTest {
    private fun snapshot() = DemoData.snapshot(DemoData.state(Path.of("/tmp/demo")).pulls.first())
    private fun draft(path: String = "src/AuthService.cs") = ReviewDraft(account = "you", repo = "demo/acme", pr = 142,
        kind = DraftKind.INLINE, body = "Check null input", aiGenerated = true,
        anchor = LineAnchor("demo-head", path, DiffSide.RIGHT, 8, 8))

    @Test fun `feedback preview formats code and hides publication markers without changing comments`() {
        val thread = snapshot().threads.single()
        val original = thread.comments.first().copy(body = "Expected `ValueError`.\n\n<!-- prostacked:abc-123 -->")
        SwingUtilities.invokeAndWait {
            val preview = aiFeedbackPreview(listOf(thread.copy(comments = listOf(original))))
            val page = preview.viewport.view as ReviewPage
            val body = page.components.filterIsInstance<javax.swing.JEditorPane>().single()
            assertContains(body.text, "<code>ValueError</code>")
            assertFalse(body.text.contains("prostacked:"))
            assertEquals(0, body.caretPosition)
            assertContains(original.body, "prostacked:abc-123")
        }
    }

    @Test fun `file indicators follow AI drafts while excluding manual stale and unrelated comments`() {
        val snap = snapshot()
        val ai = draft()
        val drafts = listOf(ai, ai.copy(id = "ready", state = DraftState.READY),
            ai.copy(id = "manual", aiGenerated = false), ai.copy(id = "published", state = DraftState.PUBLISHED),
            ai.copy(id = "otherPr", pr = 141), ai.copy(id = "stale", anchor = ai.anchor!!.copy(commit = "old")),
            draft("missing.cs"))
        assertEquals(mapOf("src/AuthService.cs" to 3), aiCommentsByFile(snap, drafts))
        assertTrue(aiCommentsByFile(snap, emptyList()).isEmpty())
    }
    @Test fun `published AI comments keep an indicator without counting their local draft twice`() {
        val ai = draft().copy(state = DraftState.PUBLISHED)
        val snap = snapshot()
        val original = snap.threads.single()
        val published = original.comments.single().copy(author = "you", body = ai.publishedBody)
        val copilot = published.copy(id = 2, author = "copilot", body = "Supplied review", isCopilotReview = true)
        val reply = draft().copy(id = "reply", kind = DraftKind.REPLY, anchor = null, threadId = original.id)
        val threads = listOf(original.copy(comments = listOf(published, copilot)),
            original.copy(id = "outdated", outdated = true, comments = listOf(copilot)))
        assertEquals(mapOf("src/AuthService.cs" to 3), aiCommentsByFile(snap.copy(threads = threads), listOf(ai, reply)))
    }
    @Test fun `review animation stops and cannot restart after disposal`() {
        SwingUtilities.invokeAndWait {
            var repaints = 0
            val animation = AiReviewAnimation { repaints++ }
            assertFalse(animation.isRunning)
            animation.update(true); assertTrue(animation.isRunning)
            animation.update(true); assertEquals(1, repaints)
            animation.update(false); assertFalse(animation.isRunning)
            animation.update(true); animation.dispose()
            assertFalse(animation.isRunning)
            animation.update(true); assertFalse(animation.isRunning)
        }
    }
    @Test fun `review comments opens the first AI marked file in diff navigation order`() {
        val snap = snapshot()
        val comments = listOf(draft("tests/AuthServiceTests.cs"), draft("docs/authentication.md"), draft())
        assertEquals("docs/authentication.md", firstAiCommentFile(snap, comments)?.path)
        assertEquals("src/AuthService.cs", firstAiCommentFile(snap, listOf(draft()))?.path)
        assertNull(firstAiCommentFile(snap, listOf(draft().copy(aiGenerated = false), draft("missing.cs"))))
        assertNull(firstAiCommentFile(snap, listOf(draft().let { it.copy(anchor = it.anchor!!.copy(commit = "old")) })))
    }
}
