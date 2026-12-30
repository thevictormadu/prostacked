package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.util.concurrent.CancellationException
import kotlin.test.*

class StackOperationFeedbackTest {
    @Test fun `rebase recovery survives a failed refresh but never leaks into a different stack`() {
        val repo = Repository(java.nio.file.Path.of("/tmp/repository"), "acme", "app")
        val stack = PrStack(1, "main", listOf(StackLayer("feature", 10)))
        val feedback = stackSuccessFeedback("Rebase whole stack", "", true).copy(repository = repo.slug, stack = stack)
        val state = WorkspaceState(repository = repo, stack = stack, stackFeedback = feedback,
            stackDetails = StackDetails(stack, emptyList(), "feature"), stackDetailsError = "Refresh failed")
        assertTrue(hasPausedStackRebase(state))
        assertFalse(hasPausedStackRebase(state.copy(stackDetailsError = null)))
        assertFalse(hasPausedStackRebase(state.copy(stack = PrStack(2, "main", listOf(StackLayer("other", 11))))))
    }
    @Test fun `all stack mutation labels have useful completion titles`() {
        for (label in listOf("Creating stack", "Adding stack layer", "Push stack", "Sync stack", "Continue rebase", "Abort rebase") + StackRebaseMode.entries.map { it.label })
            assertNotNull(operationCompletionTitle(label), label)
        val merge = stackSuccessFeedback("Merging stack", "Queued", false)
        assertEquals("Stack merge submitted", merge.title)
        assertTrue(merge.detail.contains("queue"))
        assertEquals("Queued", merge.output)
    }

    @Test fun `paused rebase is a warning even when CLI exits successfully`() {
        val result = stackSuccessFeedback("Rebase whole stack", "Resolve conflicts", true)
        assertEquals(StackFeedbackKind.WARNING, result.kind)
        assertTrue(result.rebasePaused)
        assertTrue(result.detail.contains("Continue rebase"))
        assertTrue(result.detail.contains("Abort rebase"))
    }

    @Test fun `a finished rebase stops being shown as paused before details reload`() {
        val stack = PrStack(1, "main", listOf(StackLayer("one", 1)))
        val details = dev.prostacked.core.StackDetails(stack, emptyList(), "one", rebaseInProgress = true, pausedBranch = "one")
        val state = WorkspaceState(stack = stack, stackDetails = details)
        assertTrue(hasPausedStackRebase(state))
        val finished = state.withoutPausedRebase(stack)
        kotlin.test.assertFalse(hasPausedStackRebase(finished)); kotlin.test.assertNull(finished.stackDetails?.pausedBranch)
        assertEquals(state, state.withoutPausedRebase(PrStack(2, "main", listOf(StackLayer("other", 3)))))
        assertEquals(state, state.withoutPausedRebase(null))
    }

    @Test fun `conflict banner offers a push once conflicts are resolved locally`() {
        javax.swing.SwingUtilities.invokeAndWait {
            val calls = mutableListOf<String>()
            val banner = MergeConflictBanner(onPush = { calls.add("push") }) { calls.add("resolve") }
            fun links(c: java.awt.Container): List<javax.swing.AbstractButton> = c.components.flatMap {
                listOfNotNull(it as? javax.swing.AbstractButton) + if (it is java.awt.Container) links(it) else emptyList()
            }
            fun shown() = links(banner.panel).filter { it.isVisible }
            banner.update("Conflict", null, true)
            assertEquals(listOf("Resolve conflicts…"), shown().map { it.text }); shown().single().doClick()
            banner.update("Resolved locally", null, true, needsPush = true)
            assertEquals(listOf("Push stack…"), shown().map { it.text }); shown().single().doClick()
            assertEquals(listOf("resolve", "push"), calls)
            banner.update("Resolved locally", null, false, needsPush = true)
            kotlin.test.assertFalse(shown().single().isEnabled)
        }
    }

    @Test fun `failed declined and cancelled operations retain actionable details`() {
        val failed = stackFailureFeedback("Sync stack", IllegalStateException("Network unavailable"), false)
        assertEquals(StackFeedbackKind.ERROR, failed.kind)
        assertTrue(failed.detail.contains("Network unavailable"))
        val declined = stackFailureFeedback("Push stack", StackCommandDeclined("Push refused"), false)
        assertEquals(StackFeedbackKind.WARNING, declined.kind)
        assertTrue(declined.title.contains("not completed"))
        val cancelled = stackFailureFeedback("Sync stack", CancellationException("Stopped"), false)
        assertTrue(cancelled.title.endsWith("cancelled"))
        assertTrue(cancelled.detail.contains("does not undo"))
    }

    @Test fun `adding layers names what was added and what was not`() {
        val stack = PrStack(1, "main", listOf(StackLayer("one", 1)))
        assertEquals("3 stack layers added", stackAddFeedback(StackAddResult(stack, listOf("a", "b", "c"))).title)
        val stopped = stackAddFeedback(StackAddResult(stack, listOf("a"), listOf("b", "c"), error = IllegalStateException("Hook failed")))
        assertEquals("Adding layers stopped: 1 of 3 added", stopped.title)
        assertEquals(StackFeedbackKind.ERROR, stopped.kind)
        listOf("Added: a", "Not added: b, c", "Hook failed").forEach { assertTrue(it in stopped.detail, it) }
        val cancelled = stackAddFeedback(StackAddResult(stack, listOf("a"), listOf("b"), error = CancellationException()))
        assertEquals(StackFeedbackKind.WARNING, cancelled.kind)
    }

    @Test fun `partial push reports warnings rather than a second success`() {
        val partial = stackSubmissionFeedback(StackSubmissionResult("Pushed", listOf("PR #4: readiness update failed")), false)
        assertEquals(StackFeedbackKind.WARNING, partial.kind)
        assertTrue(partial.detail.contains("PR #4"))
        assertEquals("Pushed", partial.output)
        val complete = stackSubmissionFeedback(StackSubmissionResult("Pushed", emptyList()), false)
        assertEquals(StackFeedbackKind.INFORMATION, complete.kind)
    }

    @Test fun `unstack partial completion and cancellation are never reported as success`() {
        val partial = stackRemovalFeedback(StackRemovalResult(true, listOf("unstack"), "Branch deletion failed"))
        assertEquals(StackFeedbackKind.ERROR, partial.kind)
        assertEquals("unstack", partial.output)
        val cancelled = stackRemovalFeedback(StackRemovalResult(true, listOf("unstack"), "Cancelled after unstack", true))
        assertEquals("Unstack cancelled", cancelled.title)
        assertEquals(StackFeedbackKind.WARNING, cancelled.kind)
    }

    @Test fun `toolbar activity maps stable operation labels to the correct action`() {
        assertTrue(stackToolbarRunning("Push stack…", "Pushing stack"))
        assertTrue(stackToolbarRunning("Push stack…", "Loading stack review states"))
        assertTrue(stackToolbarRunning("Rebase…", "Rebase upstack"))
        assertTrue(stackToolbarRunning("Unstack…", "Unstacking"))
        assertTrue(stackToolbarRunning("More stack actions", "Merging stack"))
        assertFalse(stackToolbarRunning("Push stack…", "Loading stack details"))
        assertFalse(stackToolbarRunning("Sync stack…", null))
    }
}
