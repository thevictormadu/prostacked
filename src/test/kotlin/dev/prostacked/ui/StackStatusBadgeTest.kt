package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class StackStatusBadgeTest {
    private val stack = PrStack(4, "main", listOf(StackLayer("one", 1, "open"), StackLayer("two", 2, "open")))
    private fun pr(number: Int) = PullRequest(number, "PR", "", "me", if (number == 1) "one" else "two",
        "main", "head", "base", "open", false, "", "", "owner/repo")

    @Test fun `stack actions require verified tracking for this checkout`() {
        val details = StackDetails(stack, emptyList(), "one", tracking = StackTracking.MISSING)
        val state = WorkspaceState(stack = stack, branch = "one", stackDetails = details)
        assertTrue(state.canRegisterStack())
        assertFalse(state.canOperateStack())
        assertFalse(state.copy(offline = true).canRegisterStack())
        assertFalse(state.copy(stackDetails = details.copy(rebaseInProgress = true)).canRegisterStack())
        assertFalse(state.copy(stackDetails = details.copy(tracking = StackTracking.DIFFERENT)).canRegisterStack())
        val tracked = state.copy(stackDetails = details.copy(tracking = StackTracking.TRACKED))
        assertTrue(tracked.canOperateStack())
        assertFalse(tracked.canRegisterStack())
        assertFalse(tracked.copy(branch = "two").canOperateStack())
        assertFalse(tracked.copy(stackDetailsError = "refresh failed").canOperateStack())
    }

    @Test fun `checkout prompt offers active layers only when outside the stack`() {
        val state = WorkspaceState(stack = stack, branch = "main")
        assertEquals(listOf("two", "one"), state.stackCheckoutChoices().map { it.branch })
        assertTrue(state.copy(branch = "one").stackCheckoutChoices().isEmpty())
        assertTrue(state.copy(offline = true).stackCheckoutChoices().isEmpty())
        val rows = listOf(StackLayerDetails(stack.layers.first().copy(state = "merged")), StackLayerDetails(stack.layers.last()))
        val details = StackDetails(stack, rows, "other")
        assertEquals("two", state.copy(branch = "other", stackDetails = details).stackCheckoutChoices().single().branch)
        assertTrue(state.copy(stackDetails = details.copy(rebaseInProgress = true)).stackCheckoutChoices().isEmpty())
    }

    @Test fun `only the highest priority badge is shown with affected layers`() {
        val checks = pr(1).copy(checksStatus = "FAILURE")
        val review = pr(2).copy(reviewDecision = "CHANGES_REQUESTED", mergeable = "behind")
        val status = stackStatusBadge(stack, listOf(checks, review))!!
        assertEquals("Checks failing", status.label)
        assertEquals(listOf("Checks failing", "Changes requested", "Needs sync"),
            stackStatusBadges(stack, listOf(checks, review)).map { it.label })
        assertContains(status.tooltip, "1 of 2 active layers")
        assertContains(status.tooltip, "one (#1)")
        assertEquals("Changes requested", stackStatusBadge(stack, listOf(pr(1), review))?.label)
        assertEquals("Needs sync", stackStatusBadge(stack, listOf(pr(1), review.copy(reviewDecision = "")))?.label)
    }

    @Test fun `unknown and completed layers do not imply problems`() {
        assertNull(stackStatusBadge(stack, emptyList()))
        assertNull(stackStatusBadge(stack, listOf(pr(1).copy(state = "merged", checksStatus = "FAILURE"),
            pr(2).copy(state = "closed", reviewDecision = "CHANGES_REQUESTED"))))
    }

    @Test fun `confirmed local rebase requirement is scoped to its stack`() {
        val details = StackDetails(stack, listOf(StackLayerDetails(stack.layers.first(), needsRebase = true)), "one")
        assertEquals("Needs sync", stackStatusBadge(stack, emptyList(), details)?.label)
        assertNull(stackStatusBadge(stack.copy(number = 5), emptyList(), details))
    }
}
