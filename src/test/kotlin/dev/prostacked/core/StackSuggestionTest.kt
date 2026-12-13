package dev.prostacked.core

import org.junit.jupiter.api.Test
import kotlin.test.*

class StackSuggestionTest {
    private fun pr(n: Int, head: String, base: String) = PullRequest(n, "PR $n", "", "me", head, base, "h", "b", "open", false, "", "", "owner/repo")
    @Test fun `suggestion requires matching open same repository PRs outside an existing stack`() {
        val parent = pr(1, "feature/base", "main")
        val child = pr(2, "feature/child", parent.head)
        assertTrue(canSuggestStack("owner/repo", child, parent, emptyList()))
        assertFalse(canSuggestStack("owner/repo", child, parent.copy(state = "merged"), emptyList()))
        assertFalse(canSuggestStack("owner/repo", child.copy(headRepository = "fork/repo"), parent, emptyList()))
        assertFalse(canSuggestStack("owner/repo", child, parent, listOf(PrStack(1, "main", listOf(StackLayer(parent.head, 1))))))
    }
    @Test fun `discovery resolves ancestors bottom first and rejects cycles`() {
        val bottom = pr(1, "one", "main")
        val middle = pr(2, "two", "one")
        val top = pr(3, "three", "two")
        assertEquals(listOf(bottom, middle, top), stackPullChain("owner/repo", top) { p -> listOf(bottom, middle).find { it.head == p.base } })
        assertFailsWith<IllegalArgumentException> { stackPullChain("owner/repo", top) { p -> if (p.number == 3) middle else top.copy(head = "one") } }
    }
}
