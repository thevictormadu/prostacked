package dev.prostacked.ui

import dev.prostacked.core.PullRequest
import dev.prostacked.core.Repository
import java.nio.file.Path
import kotlin.test.*

class CurrentPullRequestWidgetTest {
    private fun pr(number: Int, head: String, fork: String = "acme/app", state: String = "open") =
        PullRequest(number, "PR $number", "", "me", head, "main", "h", "b", state, false, "", "", fork)

    @Test fun `widget follows the open PR for the checked-out branch of this repository`() {
        val repo = Repository(Path.of("."), "acme", "app")
        val pulls = listOf(pr(1, "feature", fork = "someone/app"), pr(2, "feature", state = "merged"), pr(3, "feature"), pr(4, "other"))
        assertEquals(3, currentBranchPull(WorkspaceState(repo, "me", pulls, branch = "feature"))?.number)
        assertNull(currentBranchPull(WorkspaceState(repo, "me", pulls, branch = "main")))
        assertContains(currentPullTooltip(pr(3, "feature")), "#3")
    }
}
