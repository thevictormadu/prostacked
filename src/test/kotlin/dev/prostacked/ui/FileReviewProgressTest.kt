package dev.prostacked.ui

import dev.prostacked.core.ChangedFile
import org.junit.jupiter.api.Test
import kotlin.test.*

class FileReviewProgressTest {
    private fun file(viewed: Boolean?) = ChangedFile("file.kt", null, "modified", 1, 0, null, viewed)
    @Test fun `progress counts viewed files and labels completion as viewed`() {
        val partial = fileReviewProgress(listOf(file(true), file(false), file(false)))
        assertEquals(33, partial.percent)
        assertEquals("1 of 3 files viewed · 33%", partial.caption)
        assertEquals("All files viewed · 100%", fileReviewProgress(listOf(file(true))).caption)
        assertEquals(0, fileReviewProgress(listOf(file(false))).percent)
    }
    @Test fun `missing viewed data and empty PRs never imply completed review`() {
        assertNull(fileReviewProgress(listOf(file(true), file(null))).percent)
        assertEquals("Viewed status unavailable", fileReviewProgress(listOf(file(null))).caption)
        assertEquals("No changed files", fileReviewProgress(emptyList()).caption)
    }
}
