package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class ReviewCommentNavigationTest {
    private val snapshot = DemoData.snapshot(DemoData.state(Path.of("/tmp/demo")).pulls.first())
    @Test fun `conversation target retains diff side file and current commit and line`() {
        val thread = snapshot.threads.first().copy(side = DiffSide.LEFT, line = 4, resolved = true)
        val target = reviewCommentTarget(snapshot, thread)!!
        assertEquals(thread.path, target.path); assertEquals(DiffSide.LEFT, target.side)
        assertEquals(snapshot.pr.headSha, target.commit); assertEquals(4, target.line)
        assertNotEquals(target.requestId, reviewCommentTarget(snapshot, thread)!!.requestId)
    }
    @Test fun `outdated missing and invalid lines are not scrolled to as current code`() {
        val thread = snapshot.threads.first()
        listOf(thread.copy(outdated = true), thread.copy(line = null), thread.copy(line = 0), thread.copy(path = "removed.kt"))
            .forEach { assertNull(reviewCommentTarget(snapshot, it)) }
    }
}
