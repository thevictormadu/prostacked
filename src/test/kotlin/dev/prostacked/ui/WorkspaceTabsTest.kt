package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class WorkspaceTabsTest {
    private val home = DemoData.state(Path.of("/work/review"))
    private val pr = home.pulls.first()

    @Test fun `creation tabs are temporary and keyed by head until publication`() {
        val target = WorkspaceTarget(creationHead = pr.head)
        assertEquals("New PR", target.title)
        assertFalse(target.restorable)
        assertEquals(target, WorkspaceTarget(creationHead = pr.head))
        assertNotEquals(target, WorkspaceTarget(creationHead = "other"))
        val layer = WorkspaceTarget(creationHead = pr.head, creationBase = "below")
        assertEquals("New PR", layer.title); assertFalse(layer.restorable); assertNotEquals(target, layer)
        val published = WorkspaceTarget(pr = pr.number)
        assertNotEquals(target, published)
        assertTrue(published.restorable)
        assertEquals("PR #${pr.number}", published.title)
        assertTrue(WorkspaceTarget.of(home.stacks.first()).restorable)
    }

    @Test fun `new stack is a single temporary target distinct from local and published stacks`() {
        val form = WorkspaceTarget(newStack = true)
        assertEquals("New Stack", form.title)
        assertEquals(form, WorkspaceTarget(newStack = true))
        assertFalse(form.restorable)
        assertNotEquals(form, WorkspaceTarget(creationHead = "main"))
        val stack = PrStack(null, "main", listOf(StackLayer("bottom", null), StackLayer("top", null)))
        val local = WorkspaceTarget.of(stack)
        assertNotEquals(form, local)
        assertEquals("Stack · top", local.title)
        assertTrue(local.restorable)
        val published = stack.copy(number = 360)
        assertTrue(sameStack(stack, published))
        assertEquals("Stack #360", WorkspaceTarget.of(published).title)
    }

    @Test fun `publishing a draft updates the inbox once without replacing other reviews`() {
        val created = pr.copy(number = 999, draft = true)
        val form = home.tabInitialState()
        val after = form.withCreatedPull(created)
        val inbox = home.withRepositoryChanges(form, after)
        assertEquals(listOf(created) + home.pulls, inbox.pulls)
        assertEquals(inbox, inbox.withCreatedPull(created))
        val other = home.tabInitialState().copy(snapshot = DemoData.snapshot(pr), discussionDraft = "in progress")
        assertEquals(other.copy(pulls = inbox.pulls), other.withRepositoryChanges(home, inbox))
    }

    @Test fun `background completions keep the destination review and draft private`() {
        val reviewing = home.tabInitialState().copy(snapshot = DemoData.snapshot(pr), busy = true,
            aiReviewRunning = true, selectedDiffPath = "one", discussionDraft = "first")
        val other = home.tabInitialState().copy(snapshot = DemoData.snapshot(home.pulls[1]),
            selectedDiffPath = "two", discussionDraft = "second", showDrafts = true)
        val complete = reviewing.copy(branch = "next", busy = false, aiReviewRunning = false,
            pulls = home.pulls.drop(1), discussionDraft = "generated")
        val updated = other.withRepositoryChanges(reviewing, complete)
        assertEquals(other.copy(branch = "next", pulls = complete.pulls), updated)
        assertNull(reviewing.tabInitialState().snapshot)
        assertFalse(reviewing.tabInitialState().busy)
        assertNull(reviewing.tabInitialState().discussionDraft)
    }

    @Test fun `tabs distinguish type account and worktree while retaining identity across refresh`() {
        val stack = home.stacks.first()
        val target = WorkspaceTarget.of(stack)
        assertEquals(target, WorkspaceTarget.of(stack.copy(locallyModified = true)))
        assertNotEquals(target, WorkspaceTarget(pr = stack.number))
        assertNotEquals(home.tabScope(), home.copy(account = "other").tabScope())
        assertNotEquals(home.tabScope(), DemoData.state(Path.of("/other")).tabScope())
        assertEquals(home.tabScope(), home.copy(branch = "other").tabScope())
        for (item in home.stacks) {
            val original = WorkspaceTarget.of(item)
            assertEquals(item, json.fromJson(json.toJson(original), WorkspaceTarget::class.java).resolve(home.stacks))
        }
    }

    @Test fun `type overrides grouping and collapsed stacks retain their heading and standalone PRs`() {
        assertFalse(InboxType.PULLS.grouped(true))
        assertTrue(InboxType.STACKS.grouped(false))
        assertTrue(InboxType.ALL.grouped(true))
        assertFalse(InboxType.ALL.grouped(false))
        val group = groupInbox(home.pulls, home.stacks).single()
        val groups = group.visible.associate { it.number to group }
        val rows = orderInbox(home.pulls, groups, setOf(group.key))
        assertEquals(listOf(group.visible.first()), rows.filter { it.number in groups })
        assertEquals(home.pulls.filterNot { it.number in groups }, rows.drop(1))
    }

    @Test fun `green requires readiness and conflicts take precedence over pending approval`() {
        val ready = pr.copy(mergeable = "clean", reviewDecision = "APPROVED", checksStatus = "SUCCESS")
        assertEquals(MergeIndicator.READY, ready.indicator()?.kind)
        assertNull(ready.copy(draft = true).indicator())
        assertNull(ready.copy(state = "merged").indicator())
        assertNull(ready.copy(state = "closed").indicator())
        assertNull(ready.copy(mergeable = "unknown").indicator())
        assertEquals(MergeIndicator.WAITING, ready.copy(checksStatus = "PENDING").indicator()?.kind)
        assertEquals(MergeIndicator.WAITING, ready.copy(reviewDecision = "REVIEW_REQUIRED").indicator()?.kind)
        val blocked = ready.copy(mergeable = "dirty", checksStatus = "FAILURE", reviewDecision = "REVIEW_REQUIRED").indicator()!!
        assertEquals(MergeIndicator.BLOCKED, blocked.kind)
        assertContains(blocked.explanation, "Merge conflicts")
        assertContains(blocked.explanation, "Checks are failing")
        assertContains(blocked.explanation, "approval pending")
        assertEquals(MergeIndicator.BLOCKED, ready.copy(reviewDecision = "CHANGES_REQUESTED").indicator()?.kind)
    }
}
