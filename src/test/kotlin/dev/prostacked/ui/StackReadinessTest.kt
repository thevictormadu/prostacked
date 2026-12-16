package dev.prostacked.ui

import dev.prostacked.core.StackLayer
import dev.prostacked.core.StackDetails
import dev.prostacked.core.PrStack
import dev.prostacked.core.StackLayerDetails
import org.junit.jupiter.api.Test
import kotlin.test.*

class StackReadinessTest {
    private val open = StackLayerDetails(StackLayer("feature", 349, "open"), draft = false, checks = "SUCCESS")

    @Test fun `only otherwise ready layers inherit a blocker and clear it after refresh`() {
        val bottom = open.copy(mergeState = "CLEAN", reviewDecision = "REVIEW_REQUIRED")
        val middle = open.copy(layer = StackLayer("next", 350, "open"), mergeState = "CLEAN")
        val top = middle.copy(layer = StackLayer("top", 351, "open"))
        val stack = PrStack(348, "main", listOf(bottom.layer, middle.layer, top.layer))
        fun rows(base: StackLayerDetails, last: StackLayerDetails = top) =
            stackDisplayRows(stack, StackDetails(stack, listOf(base, middle, last), "top"), "top")
        val conflict = bottom.copy(mergeState = "DIRTY")
        val conflicted = rows(conflict, top.copy(mergeState = "UNSTABLE", checks = "FAILURE", onlyOptionalCheckIssues = true))
        assertEquals(listOf("blocked downstack", "blocked downstack", "not ready", "base"), conflicted.map { it.badge })
        assertContains(conflicted.first().downstackBlocker!!, "Resolve merge conflicts")
        assertTrue(conflict.hasConflicts)
        assertFalse(conflict.copy(layer = conflict.layer.copy(state = "merged")).hasConflicts)
        assertFalse(bottom.hasConflicts)
        val blocked = rows(bottom)
        assertEquals(listOf("blocked downstack", "blocked downstack", "not ready", "base"), blocked.map { it.badge })
        assertContains(blocked.first().downstackBlocker!!, "PR #349 — Required reviews")
        assertNotEquals(stackNodeColor(blocked.first().badge), stackNodeColor("not ready"))
        assertEquals("not ready", rows(bottom, top.copy(checks = "FAILURE")).first().badge)
        assertEquals("ready", rows(bottom.copy(reviewDecision = "APPROVED")).first().badge)
        assertEquals("ready", rows(bottom.copy(layer = bottom.layer.copy(state = "merged"))).first().badge)
    }

    @Test fun `verified optional failures allow merge through while required failures block the stack`() {
        val bottom = open.copy(mergeState = "UNSTABLE", checks = "FAILURE", onlyOptionalCheckIssues = true)
        val top = open.copy(layer = StackLayer("next", 350, "open"), mergeState = "CLEAN")
        val stack = PrStack(348, "main", listOf(bottom.layer, top.layer))
        val details = StackDetails(stack, listOf(bottom, top), "next")
        assertEquals("unstable", bottom.badgeState())
        assertNotEquals(stackNodeColor("ready"), stackNodeColor("unstable"))
        assertEquals("ready", bottom.copy(checks = "PENDING").badgeState())
        assertTrue(canMergeThrough(stack, details, 349))
        assertEquals("ready", stackDisplayRows(stack, details, "next").first().badge)
        val blocked = details.copy(layers = listOf(bottom.copy(reviewDecision = "REVIEW_REQUIRED"),
            top.copy(checks = "FAILURE", onlyOptionalCheckIssues = true)))
        assertEquals("blocked downstack", stackDisplayRows(stack, blocked, "next").first().badge)
        assertTrue(canMergeThrough(stack, details, 350))
        assertFalse(canMergeThrough(stack, details.copy(layers = listOf(bottom.copy(onlyOptionalCheckIssues = false), top)), 350))
    }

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
