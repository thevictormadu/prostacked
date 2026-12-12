package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class MergeActionAvailabilityTest {
    @Test fun `offline busy and inactive checkouts disable a previously mergeable PR`() {
        val pr = PullRequest(7, "Title", "", "alex", "feature", "main", "head", "base", "open", false, "", "", "acme/app", mergeable = "clean")
        val snapshot = ReviewSnapshot(pr, emptyList(), emptyList(), emptyList(), emptyList(), "head")
        val state = WorkspaceState(branch = "feature", snapshot = snapshot)
        assertNull(state.mergeActionBlockedReason())
        assertNotNull(state.copy(offline = true).mergeActionBlockedReason())
        assertNotNull(state.copy(busy = true).mergeActionBlockedReason())
        assertNotNull(state.copy(branch = "main").mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = null).mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = snapshot.copy(pr = pr.copy(mergeable = "blocked"))).mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = snapshot.copy(checks = listOf(CheckResult("Tests", "completed", "failure", "")))).mergeActionBlockedReason())
        assertNotNull(state.copy(snapshot = snapshot.copy(checks = listOf(CheckResult("Tests", "in_progress", "", "")))).mergeActionBlockedReason())
    }
}
