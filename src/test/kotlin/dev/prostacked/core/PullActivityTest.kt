package dev.prostacked.core

import kotlin.test.*

class PullActivityTest {
    private fun pr(number: Int, author: String = "alex", reviewers: List<String> = emptyList(), decision: String = "",
                   checks: String = "", state: String = "open", optionalOnly: Boolean = false) =
        PullRequest(number, "PR $number", "", author, "feature/$number", "main", "sha$number", "base", state, false, "", "", "acme/app",
            reviewDecision = decision, checksStatus = checks, requestedReviewers = reviewers, onlyOptionalCheckIssues = optionalOnly)

    @Test fun `first load only sets the baseline`() {
        assertTrue(pullActivity("me", emptyList(), listOf(pr(1, reviewers = listOf("me")))).isEmpty())
    }

    @Test fun `new review requests on others' open PRs are reported once`() {
        val before = listOf(pr(1), pr(2, reviewers = listOf("me")))
        val after = listOf(pr(1, reviewers = listOf("ME")), pr(2, reviewers = listOf("me")), pr(3, reviewers = listOf("me")),
            pr(4, author = "me", reviewers = listOf("me")), pr(5, reviewers = listOf("me"), state = "closed"))
        assertEquals(listOf(1, 3), pullActivity("me", before, after).map { it.pr.number })
    }

    @Test fun `my PRs report review outcomes and newly failing checks`() {
        val before = listOf(pr(1, "me", decision = "REVIEW_REQUIRED", checks = "PENDING"), pr(2, "me", checks = "PENDING"),
            pr(3, "me", decision = "APPROVED", checks = "FAILURE"), pr(4, "alex", checks = "PENDING"))
        val after = listOf(pr(1, "me", decision = "APPROVED", checks = "FAILURE"), pr(2, "me", decision = "CHANGES_REQUESTED", checks = "ERROR", optionalOnly = true),
            pr(3, "me", decision = "APPROVED", checks = "FAILURE"), pr(4, "alex", checks = "FAILURE"))
        assertEquals(listOf(1 to PullActivityKind.APPROVED, 1 to PullActivityKind.CHECKS_FAILED, 2 to PullActivityKind.CHANGES_REQUESTED),
            pullActivity("me", before, after).map { it.pr.number to it.kind })
    }
}
