package dev.prostacked.ui

import dev.prostacked.core.ChangedFile
import org.junit.jupiter.api.Test
import kotlin.test.*

class FileReviewProgressTest {
    private fun file(viewed: Boolean?) = ChangedFile("file.kt", null, "modified", 1, 0, null, viewed)
    @Test fun `file count includes viewed progress`() {
        assertEquals("Viewed 3 of 4 files", fileReviewProgress(listOf(file(true), file(true), file(true), file(false))))
        assertEquals("Viewed 1 of 1 file", fileReviewProgress(listOf(file(true))))
        assertEquals("Viewed 0 of 1 file", fileReviewProgress(listOf(file(false))))
    }

    @Test fun `missing viewed data and empty lists show only the file count`() {
        assertEquals("2 files", fileReviewProgress(listOf(file(true), file(null))))
        assertEquals("1 file", fileReviewProgress(listOf(file(null))))
        assertEquals("0 files", fileReviewProgress(emptyList()))
    }
}
