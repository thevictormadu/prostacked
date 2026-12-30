package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class MergeActionAvailabilityTest {
    @Test fun `published PR merge checks readiness and stack merges need no local checkout`() {
        val pr = PullRequest(7, "Title", "", "alex", "feature", "main", "head", "base", "open", false, "", "", "acme/app", mergeable = "clean")
        val snapshot = ReviewSnapshot(pr, emptyList(), emptyList(), emptyList(), emptyList(), "head")
        val state = WorkspaceState(branch = "feature", snapshot = snapshot)
        assertNull(state.mergeActionBlockedReason())
        val optional = pr.copy(mergeable = "unstable", checksStatus = "FAILURE", onlyOptionalCheckIssues = true)
        val issues = listOf(CheckResult("Lint", "completed", "failure", ""))
        assertNull(state.copy(snapshot = snapshot.copy(pr = optional, checks = issues)).mergeActionBlockedReason())
        assertEquals(MergeIndicator.READY, optional.indicator()?.kind)
        assertEquals("unstable", optional.displayState())
        assertEquals(UNSTABLE_HINT, optional.indicator()?.explanation)
        assertEquals("open", optional.copy(checksStatus = "PENDING").displayState())
        assertEquals("open", optional.copy(reviewDecision = "REVIEW_REQUIRED").displayState())
        assertEquals("draft", optional.copy(draft = true).displayState())
        assertEquals("merged", optional.copy(state = "merged").displayState())
        assertNotNull(state.copy(offline = true).mergeActionBlockedReason())
        assertNotNull(state.copy(busy = true).mergeActionBlockedReason())
        assertNull(state.copy(branch = "main").mergeActionBlockedReason())
        val stack = PrStack(1, "main", listOf(StackLayer("feature", 7)))
        assertNull(state.copy(branch = "main", stacks = listOf(stack)).mergeActionBlockedReason())
        assertNotNull(state.copy(stacks = listOf(stack.copy(locallyModified = true))).mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = null).mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = snapshot.copy(pr = pr.copy(mergeable = "blocked"))).mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = snapshot.copy(checks = listOf(CheckResult("Tests", "completed", "failure", "")))).mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = snapshot.copy(checks = listOf(CheckResult("Tests", "in_progress", "", "")))).mergeActionBlockedReason())
    }

    @Test fun `a PR awaiting approval says so in the header and merge menu`() {
        val pr = PullRequest(7, "Title", "", "alex", "feature", "main", "head", "base", "open", false, "", "", "acme/app",
            mergeable = "blocked", reviewDecision = "REVIEW_REQUIRED", checksStatus = "SUCCESS")
        val state = WorkspaceState(branch = "feature", snapshot = ReviewSnapshot(pr, emptyList(), emptyList(), emptyList(), emptyList(), "head"))
        assertEquals("Merge PR… (approval required)", mergeMenuText(state.mergeActionBlockedReason()))
        assertEquals("Approval required before merging", pr.approvalNote())
        assertNull(pr.copy(draft = true).approvalNote())
        assertNull(pr.copy(reviewDecision = "APPROVED").approvalNote())
        assertEquals("Merge PR…", mergeMenuText(null))
    }
}
