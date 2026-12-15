package dev.prostacked.ui

import dev.prostacked.core.*
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.Test

class PrConflictActionsTest {
    @Test fun `published and local layers use the stack workflow without matching unrelated forks`() {
        val repo = Repository(Path.of("/project"), "org", "app")
        val pr = PullRequest(4, "test", "", "alex", "feature", "main", "a", "b", "open", false, "", "", repo.slug)
        val stack = PrStack(12, "main", listOf(StackLayer("feature", 4)))
        val local = PrStack(null, "main", listOf(StackLayer("feature", null)))
        val state = WorkspaceState(repository = repo)
        assertNull(state.conflictStack(pr))
        assertEquals(stack, state.copy(stacks = listOf(stack)).conflictStack(pr))
        assertEquals(stack, state.copy(stackOrigin = stack).conflictStack(pr))
        assertEquals(local, state.copy(stacks = listOf(local)).conflictStack(pr))
        assertNull(state.copy(stacks = listOf(local)).conflictStack(pr.copy(headRepository = "fork/app")))
    }
}
