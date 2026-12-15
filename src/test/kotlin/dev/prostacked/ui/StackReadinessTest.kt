package dev.prostacked.ui

import dev.prostacked.core.StackLayer
import dev.prostacked.core.StackDetails
import dev.prostacked.core.PrStack
import dev.prostacked.core.StackLayerDetails
import org.junit.jupiter.api.Test
import kotlin.test.*

class StackReadinessTest {
    private val open = StackLayerDetails(StackLayer("feature", 349, "open"), draft = false, checks = "SUCCESS")

    @Test fun `passing checks do not bypass review requirements`() {
        val waiting = open.copy(mergeState = "BLOCKED", reviewDecision = "REVIEW_REQUIRED")
        assertEquals("not ready", waiting.badgeState())
        assertContains(waiting.mergeBlocker()!!, "Required reviews")
        assertEquals("not ready", open.copy(mergeState = "CLEAN", reviewDecision = "CHANGES_REQUESTED").badgeState())
        assertEquals("not ready", open.copy(mergeState = "DIRTY").badgeState())
        assertEquals("not ready", open.copy(checks = "PENDING").badgeState())
    }

    @Test fun `only clean published PRs show ready and terminal states take precedence`() {
        val clean = open.copy(mergeState = "CLEAN")
        assertEquals("ready", clean.badgeState())
        assertEquals("open", open.badgeState())
        assertEquals("open", open.copy(mergeState = "UNKNOWN").badgeState())
        assertEquals("draft", clean.copy(draft = true).badgeState())
        assertEquals("merged", open.copy(layer = open.layer.copy(state = "merged"), mergeState = "BLOCKED").badgeState())
    }

    @Test fun `merge through requires a ready selection and all lower layers ready or merged`() {
        val bottom = open.copy(mergeState = "CLEAN")
        val top = bottom.copy(layer = StackLayer("next", 350, "open"))
        val stack = PrStack(348, "main", listOf(bottom.layer, top.layer))
        val details = StackDetails(stack, listOf(bottom, top), "next")
        val blocked = bottom.copy(reviewDecision = "REVIEW_REQUIRED")
        val waiting = details.copy(layers = listOf(blocked, top))
        val merged = details.copy(layers = listOf(bottom.copy(layer = bottom.layer.copy(state = "merged")), top))
        assertNotEquals(stackNodeColor(blocked.badgeState()), stackNodeColor(bottom.badgeState()))
        assertFalse(canMergeThrough(stack, waiting, 349))
        assertFalse(canMergeThrough(stack, waiting, 350))
        assertFalse(canMergeThrough(stack, merged, 349))
        assertTrue(canMergeThrough(stack, merged, 350))
        val inconsistent = details.copy(layers = listOf(bottom, top.copy(repairReason = "Missing parent")))
        assertFalse(canMergeThrough(stack, inconsistent, 350))
        assertTrue(canMergeThrough(stack, details, 349))
        assertFalse(canMergeThrough(stack, null, 349))
        assertFalse(canMergeThrough(stack, details, null))
        assertFalse(canMergeThrough(stack, details.copy(layers = listOf(bottom, top.copy(draft = true))), 350))
    }

    @Test fun `restore is available outside the stack and explains operation blockers`() {
        val stack = PrStack(348, "main", listOf(open.layer))
        val repo = dev.prostacked.core.Repository(java.nio.file.Path.of("."), "owner", "repo")
        val state = WorkspaceState(repository = repo, stack = stack, branch = "main")
        assertNull(stackRestoreBlocker(state, false, stack))
        assertNull(stackRestoreBlocker(state.copy(branch = "other"), false, stack))
        assertContains(stackRestoreBlocker(state.copy(busy = true), false, stack)!!, "current operation")
        assertContains(stackRestoreBlocker(state.copy(offline = true), false, stack)!!, "Reconnect")
        val paused = StackDetails(stack, listOf(open), "feature", rebaseInProgress = true)
        assertContains(stackRestoreBlocker(state.copy(stackDetails = paused), false, stack)!!, "paused rebase")
        assertNotNull(stackRestoreBlocker(state, true, stack))
    }
}
