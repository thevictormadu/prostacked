package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.nio.file.Path
import kotlin.test.*

class FileCommentIndicatorsTest {
    private fun snapshot() = DemoData.snapshot(DemoData.state(Path.of("/tmp/demo")).pulls.first())
    private fun draft(id: String, ai: Boolean = false, state: DraftState = DraftState.DRAFT) = ReviewDraft(
        id = id, account = "you", repo = "demo/acme", pr = 142, kind = DraftKind.INLINE, body = "Check input",
        aiGenerated = ai, state = state, anchor = LineAnchor("demo-head", "src/AuthService.cs", DiffSide.RIGHT, 8, 8))

    @Test fun `files show human and AI drafts separately from all published comments`() {
        val snap = snapshot()
        val thread = snap.threads.single()
        val copilot = thread.comments.single().copy(id = 20, isCopilotReview = true)
        val threads = listOf(thread, thread.copy(id = "resolved", resolved = true, outdated = true, comments = listOf(copilot)))
        val drafts = listOf(draft("human"), draft("ai", true, DraftState.READY),
            draft("reply").copy(kind = DraftKind.REPLY, threadId = thread.id, anchor = null),
            draft("stale", state = DraftState.NEEDS_RECHECK).let { it.copy(anchor = it.anchor!!.copy(commit = "old")) },
            draft("other").copy(pr = 999), draft("general").copy(kind = DraftKind.GENERAL, anchor = null))
        assertEquals(FileCommentIndicators(4, 1, 2), fileCommentIndicators(snap.copy(threads = threads), drafts)[thread.path])
        assertEquals(FileCommentIndicators(published = 2), fileCommentIndicators(snap.copy(threads = threads), emptyList())[thread.path])
    }
    @Test fun `publication switches draft indicator to chat count immediately without a refresh gap or duplicate`() {
        val snap = snapshot().copy(threads = emptyList())
        val ai = draft("ai", true)
        assertEquals(FileCommentIndicators(1, 1, 0), fileCommentIndicators(snap, listOf(ai))[ai.anchor!!.path])
        assertEquals(FileCommentIndicators(1, 1, 0), fileCommentIndicators(snap, listOf(ai.copy(state = DraftState.PUBLISHING)))[ai.anchor.path])
        val published = ai.copy(state = DraftState.PUBLISHED)
        assertEquals(FileCommentIndicators(published = 1), fileCommentIndicators(snap, listOf(published))[ai.anchor.path])
        val comment = ReviewComment(100, "node", "you", ai.publishedBody, "", "")
        val thread = ReviewThread("thread", ai.anchor.path, 8, null, DiffSide.RIGHT, false, false, listOf(comment))
        assertEquals(FileCommentIndicators(published = 1), fileCommentIndicators(snap.copy(threads = listOf(thread)), listOf(published))[ai.anchor.path])
        assertTrue(fileCommentIndicators(snap, emptyList()).isEmpty())
    }
    @Test fun `unpublished replies and failed drafts remain visible but unrelated files do not`() {
        val snap = snapshot()
        val reply = draft("reply", true).copy(kind = DraftKind.REPLY, threadId = snap.threads.single().id, anchor = null)
        val failed = draft("failed", state = DraftState.FAILED)
        val unrelated = draft("missing").let { it.copy(anchor = it.anchor!!.copy(path = "not-in-pr.kt")) }
        assertEquals(mapOf("src/AuthService.cs" to FileCommentIndicators(2, 1, 1)), fileCommentIndicators(snap, listOf(reply, failed, unrelated)))
    }
    @Test fun `AI and human draft dots are solid and match their muted comment accents`() {
        fun render(icon: javax.swing.Icon): BufferedImage {
            val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics(); icon.paintIcon(null, g, 0, 0); g.dispose(); return image
        }
        val human = render(DraftCommentIcons.human); val ai = render(DraftCommentIcons.ai)
        assertEquals(DraftCommentIcons.amber.rgb, human.getRGB(human.width / 2, human.height / 2))
        assertEquals(ReviewCommentCard.AI_ACCENT.rgb, ai.getRGB(ai.width / 2, ai.height / 2))
        assertTrue((0 until ai.width).any { ai.getRGB(it, ai.height / 2) == ReviewCommentCard.AI_ACCENT.rgb })
        assertFalse((0 until human.width).any { human.getRGB(it, human.height / 2) == ReviewCommentCard.AI_ACCENT.rgb })
        assertFalse((0 until ai.width).any { ai.getRGB(it, ai.height / 2) == DraftCommentIcons.amber.rgb })
    }
}
