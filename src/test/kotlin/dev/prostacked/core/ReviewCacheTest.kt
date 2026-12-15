package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class ReviewCacheTest {
    @TempDir lateinit var temp: Path
    private val pr = PullRequest(1, "", "", "me", "feature", "main", "head", "base", "open", false, "", "pr", "owner/repo")
    private val snapshot = ReviewSnapshot(pr, listOf(ChangedFile("test", null, "added", 1, 0, null, true)),
        emptyList(), emptyList(), emptyList(), "head")

    @Test fun `cache replaces old snapshot and leaves no temporary files`() {
        val path = temp.resolve("review.json")
        Files.writeString(path, "old")
        cacheReview(path, snapshot) { throw it }
        assertEquals(snapshot, json.fromJson(Files.readString(path), ReviewSnapshot::class.java))
        assertEquals(listOf(path), Files.list(temp).use { it.toList() })
    }

    @Test fun `failed cache replacement reports separately and cleans up`() {
        val path = Files.createDirectory(temp.resolve("review.json"))
        Files.createFile(path.resolve("keep"))
        var failure: Exception? = null
        cacheReview(path, snapshot) { failure = it }
        assertNotNull(failure)
        assertTrue(Files.exists(path.resolve("keep")))
        assertEquals(listOf(path), Files.list(temp).use { it.toList() })
    }
}
