package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.*

class ReviewWorkflowTest {
    @TempDir lateinit var directory: Path
    private val key = ReviewSession("/worktree", "example/app", "reviewer", 42)
    private val anchor = LineAnchor("head", "src/app.kt", DiffSide.RIGHT, 2, 4)
    private fun draft(ai: Boolean) = ReviewDraft(account = key.account, repo = key.repository, pr = key.number,
        kind = DraftKind.INLINE, anchor = anchor, body = "Explain this range", aiGenerated = ai)

    @Test fun `restart restores explicit choices for unchanged drafts in this worktree account and PR only`() {
        val human = draft(false)
        val ai = draft(true)
        val drafts = listOf(human, ai)
        val store = ReviewProgressStore(directory)
        assertEquals(setOf(human.id), store.get(key).choice(drafts, "head").ids)
        val choice = ReviewSubmissionChoice(setOf(ai.id), "Checked the boundary case", "REQUEST_CHANGES")
        store.update(key) { it.remember(choice, drafts, "head").copy(file = anchor.path, draftId = ai.id) }

        val reopened = ReviewProgressStore(directory)
        val saved = reopened.get(key)
        assertEquals(anchor.path, saved.file)
        assertEquals(ai.id, saved.draftId)
        assertEquals(choice, saved.choice(drafts, "head"))
        assertEquals(emptySet(), saved.choice(listOf(human, ai.edit("Edited")), "head").ids)
        assertEquals(emptySet(), saved.choice(listOf(ai.copy(anchor = anchor.copy(endLine = 5))), "head").ids)
        assertEquals(emptySet(), saved.choice(drafts, "new head").ids)
        assertEquals("COMMENT", saved.choice(drafts, "new head").event)
        listOf(key.copy(account = "other"), key.copy(root = "/other"), key.copy(number = 43),
            key.copy(repository = "other/app")).forEach { assertEquals(ReviewProgress(), reopened.get(it)) }
    }

    @Test fun `grouping keeps standalone PRs and shows matching stack members with the first layer at the bottom`() {
        val state = DemoData.state(directory)
        val filtered = listOf(140, 143, 139, 141).map { n -> state.pulls.single { it.number == n } }
        val group = groupInbox(filtered, state.stacks).single()
        assertEquals("Stack #12 · 2 of 3 PRs", group.label)
        assertEquals(listOf(143, 141), group.visible.map { it.number })
        assertEquals(listOf(140, 143, 141, 139), orderInbox(filtered, group.visible.associate { it.number to group }).map { it.number })
        assertEquals(filtered, orderInbox(filtered, emptyMap()))
    }

    @Test fun `draft jumps distinguish two cards in one file and preserve the side and range`() {
        val state = DemoData.state(directory)
        val snapshot = DemoData.snapshot(state.pulls.first())
        val first = draft(true).copy(pr = snapshot.pr.number, anchor = LineAnchor(snapshot.pr.headSha,
            snapshot.files.first().path, DiffSide.LEFT, 1, 2))
        val second = first.copy(id = "second", anchor = first.anchor!!.copy(side = DiffSide.RIGHT, startLine = 7, endLine = 9))
        for (item in listOf(first, second)) {
            val target = assertNotNull(draftTarget(snapshot, item))
            assertEquals(item.id, target.draftId)
            assertEquals(item.anchor!!.startLine, target.startLine)
            assertEquals(item.anchor.endLine, target.line)
            assertEquals(item.anchor.side, target.side)
        }
        assertNull(draftTarget(snapshot, second.copy(anchor = second.anchor!!.copy(commit = "older"))))
        val thread = snapshot.threads.single()
        val reply = first.copy(kind = DraftKind.REPLY, threadId = thread.id, replyTo = thread.comments.first().id, anchor = null)
        assertEquals(thread.startLine, draftTarget(snapshot, reply)?.startLine)
        assertContains(draftDescription(reply), "AI draft")
        assertContains(draftDescription(reply), "separately")
    }

    @Test fun `rebase preview matches CLI direction for selected layer`() {
        val stack = DemoData.state(directory).stacks.first()
        val layers = stack.layers.map { it.branch }
        assertEquals(layers.take(2), affectedStackLayers(stack, StackRebaseMode.DOWNSTACK, layers[1]))
        assertEquals(layers.drop(1), affectedStackLayers(stack, StackRebaseMode.UPSTACK, layers[1]))
        assertEquals(layers, affectedStackLayers(stack, StackRebaseMode.WHOLE, null))
        assertFailsWith<IllegalArgumentException> { affectedStackLayers(stack, StackRebaseMode.UPSTACK, "unknown") }
    }
}
