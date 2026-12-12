package dev.prostacked.ui

import org.junit.jupiter.api.Test
import kotlin.test.*

class OperationFeedbackTest {
    @Test fun `publication and write operations have explicit completion feedback`() {
        assertEquals("Comment published", operationCompletionTitle("Publishing comment"))
        assertEquals("Review published", operationCompletionTitle("Publishing review"))
        for (label in listOf("Requesting review", "Closing PR", "Reopening PR", "Creating PR", "Marking PR ready",
            "Creating local stack", "Publishing stack PRs", "Merging stack", "Stack sync", "Stack push", "Stack rebase",
            "Stack abort", "Fixing feedback with AI", "Undoing AI fix session", "Checking out feature/auth")) {
            assertNotNull(operationCompletionTitle(label), label)
        }
        // A merge can be queued by GitHub, so completion must not claim it already merged.
        assertEquals("Pull request merge submitted", operationCompletionTitle("Merging PR"))
    }

    @Test fun `AI completion distinguishes no findings and saved comments without a duplicate generic notice`() {
        assertNull(operationCompletionTitle("Reviewing PR with AI"))
        val empty = aiReviewCompletion("acme/app", 42, 0)
        assertTrue(empty.title.contains("no issues found"))
        assertTrue(empty.detail.contains("No draft comments were added"))
        val one = aiReviewCompletion("acme/app", 42, 1)
        assertTrue(one.title.endsWith("1 finding"))
        assertTrue(one.detail.contains("Saved 1 draft comment for"))
        val many = aiReviewCompletion("acme/app", 42, 3)
        assertTrue(many.title.endsWith("3 findings"))
        assertTrue(many.detail.contains("Saved 3 draft comments"))
        assertTrue(many.detail.contains("Nothing has been published"))
        assertTrue(many.detail.contains("acme/app #42"))
    }

    @Test fun `routine reads and viewed toggles do not create success notification noise`() {
        for (label in listOf("Loading GitHub pull requests", "Refreshing pull requests and stacks", "Refreshing PR #142",
            "Loading branches", "Loading local branches", "Loading job log", "Reading local changes", "Previewing stack",
            "Reading current local stack", "Marking file viewed", "Marking file unviewed")) {
            assertNull(operationCompletionTitle(label), label)
        }
    }
}
