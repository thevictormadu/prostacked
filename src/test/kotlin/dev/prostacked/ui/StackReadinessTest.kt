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
        assertTrue(canMergeThrough(stack, inconsistent, 350), "Local history does not affect a merge on GitHub")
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

    private val stacked = listOf(349 to "one", 350 to "two", 351 to "three").map { (pr, branch) ->
        open.copy(layer = StackLayer(branch, pr, "open"), mergeState = "CLEAN") }
    private val three = PrStack(348, "main", stacked.map { it.layer })
    private fun details(vararg layers: StackLayerDetails) = StackDetails(three, layers.toList(), "three")
    private fun StackLayerDetails.merged() = copy(layer = layer.copy(state = "merged"))

    @Test fun `the entire stack merges only when every remaining layer is ready`() {
        val (one, two, top) = stacked
        assertNull(mergeEntireStackBlocker(three, details(one, two, top)))
        assertNull(mergeEntireStackBlocker(three, details(one.merged(), two, top)), "Merged layers don't count against it")
        assertEquals("already merged", mergeEntireStackBlocker(three, details(one.merged(), two.merged(), top.merged())))
        val failing = two.copy(checks = "FAILURE"); val draft = top.copy(draft = true)
        assertEquals("#350: checks are failing", mergeEntireStackBlocker(three, details(one, failing, draft)), "The lowest blocker comes first")
        assertEquals("#351: still a draft", mergeEntireStackBlocker(three, details(one, two, draft)))
        assertEquals("#349: required reviews are still outstanding", mergeEntireStackBlocker(three, details(one.copy(reviewDecision = "REVIEW_REQUIRED"), two, top)))
        assertEquals("#351: GitHub is still checking, refresh to try again", mergeEntireStackBlocker(three, details(one, two, top.copy(mergeState = "UNKNOWN"))))
        assertEquals("three: no pull request yet", mergeEntireStackBlocker(three, details(one, two, top.copy(layer = StackLayer("three", null)))))
        assertEquals("loading stack details", mergeEntireStackBlocker(three, null))
        assertEquals("push the stack first", mergeEntireStackBlocker(three.copy(locallyModified = true), details(one, two, top)))
        assertEquals("finish the rebase first", mergeEntireStackBlocker(three, details(one, two, top).copy(rebaseInProgress = true)))
        assertNull(mergeEntireStackBlocker(three, details(one, two, top.copy(repairReason = "Missing parent"))))
        assertEquals("Merge entire stack… (#350: checks are failing)", mergeEntireStackText("#350: checks are failing"))
        assertEquals("Merge entire stack…", mergeEntireStackText(null))
    }

    @Test fun `the sample stack shows its ready layer and names the blocked one`() {
        val state = DemoData.state(java.nio.file.Path.of("."))
        val stack = state.stacks.first()
        val sample = StackDetails(stack, stack.layers.mapIndexed { index, layer ->
            DemoData.layerDetails(layer, index, state.pulls.firstOrNull { it.number == layer.pr }) }, "main")
        assertEquals("ready", sample.layers.first().badgeState())
        assertEquals("#142: reviewers have requested changes", mergeEntireStackBlocker(stack, sample))
    }

    @Test fun `merging needs GitHub but no local checkout`() {
        val state = WorkspaceState(repository = dev.prostacked.core.Repository(java.nio.file.Path.of("."), "owner", "repo"),
            stack = three, stackDetails = details(*stacked.toTypedArray()), branch = "elsewhere")
        assertNull(state.mergeEntireStackBlocker()); assertTrue(state.canMergeUpTo(350))
        assertFalse(state.copy(offline = true).canMergeUpTo(350)); assertFalse(state.copy(busy = true).canMergeUpTo(350))
        assertFalse(state.copy(stackDetails = state.stackDetails!!.copy(rebaseInProgress = true)).canMergeUpTo(350))
        assertEquals("reconnect first", state.copy(offline = true).mergeEntireStackBlocker())
        assertEquals("wait for the current operation", state.copy(busy = true).mergeEntireStackBlocker())
        assertNotNull(state.copy(stackDetailsError = "Failed").mergeEntireStackBlocker())
        assertNotNull(state.copy(stack = null).mergeEntireStackBlocker())
    }

    @Test fun `merge up to names the layer and hides when it would merge everything`() {
        val all = details(*stacked.toTypedArray())
        assertEquals("Merge up to #350…", mergeUpToText(three, all, three.layers[1]))
        assertNull(mergeUpToText(three, all, three.layers[2]))
        assertEquals("Merge up to selected layer…", mergeUpToText(three, all, null))
        assertEquals("Merge up to selected layer…", mergeUpToText(three, all, StackLayer("local", null)))
        assertEquals(350, lastUnmergedLayer(three, details(stacked[0], stacked[1], stacked[2].merged()))?.pr)
    }

    @Test fun `the confirmation says how much merges`() {
        assertEquals(StackMergeText("Merge entire stack", "Merge all 3 PRs into main.", "Merge all 3 PRs"), stackMergeText(three, 351, 3, true))
        assertEquals("Merge the remaining 2 PRs into main.", stackMergeText(three, 351, 2, true).intent)
        assertEquals("Merge 1 PR", stackMergeText(three, 351, 1, true).action)
        val partial = stackMergeText(three, 350, 2, false)
        assertEquals("Merge up to #350", partial.title)
        assertEquals("Merge 2 PRs into main, up to and including #350. The layers above stay open.", partial.intent)
    }

    @Test fun `update and unpushed messages name one branch and count several`() {
        assertEquals("GitHub has a newer version of two.", updateFromGitHubText(listOf("two"), false))
        assertEquals("GitHub has newer versions of 2 layers. It rebases the remaining layers after part of a stack merges.", updateFromGitHubText(listOf("two", "three"), true))
        assertNull(unpushedMergeNote(emptyList()))
        assertEquals("two has commits that aren't on GitHub. They won't be merged.", unpushedMergeNote(listOf("two")))
        assertContains(unpushedMergeNote(listOf("two", "three"))!!, "two, three")
    }
}
