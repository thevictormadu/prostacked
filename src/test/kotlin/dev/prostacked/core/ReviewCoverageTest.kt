package dev.prostacked.core

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class ReviewCoverageTest {
    @Test fun `context files and other batches do not count or fail the review`() {
        assertEquals(setOf("src/main.kt"), assignedReviewCoverage(Path.of("/repo"), listOf("src/main.kt", "src/missed.kt"),
            listOf("src/main.kt", "context.kt", "other-batch.kt", "../outside.kt", "/elsewhere/src/missed.kt")))
    }
    @Test fun `equivalent paths and duplicates count only once`() {
        assertEquals(setOf("src/main.kt"), assignedReviewCoverage(Path.of("/repo"), listOf("src/main.kt"),
            listOf("./src/main.kt", "/repo/src/main.kt", "src/main.kt")))
    }
    @Test fun `context-only response does not pretend assigned files were inspected`() {
        assertTrue(assignedReviewCoverage(Path.of("/repo"), listOf("src/main.kt"), listOf("context.kt", "bad\u0000path")).isEmpty())
    }
}
