package dev.prostacked.core

import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class WholePrReviewTest {
    @TempDir lateinit var root: Path
    @Test fun `all changed files are reviewed with complete published content and attached task context`() {
        val git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "feature"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(root.resolve("a.txt"), "old\n"); Files.writeString(root.resolve("removed.txt"), "deleted source\n")
        git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "base"); val base = git.head()
        val fullContent = "FULL_START" + "x".repeat(1400) + "FULL_END\n"
        Files.writeString(root.resolve("a.txt"), fullContent); Files.writeString(root.resolve("b.txt"), "second file\n"); Files.delete(root.resolve("removed.txt"))
        git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "changes"); val head = git.head()
        Files.writeString(root.resolve("a.txt"), "UNCOMMITTED CONTENT MUST NOT REPLACE THE PUBLISHED FILE")
        val attachmentPath = root.resolve("ticket.md"); Files.writeString(attachmentPath, "Task ACME-123: retain the full document.")
        val prompts = mutableListOf<String>()
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() == "copilot") { prompts.add(input!!); return CommandResult(0, "{\"findings\":[]}", "") }
                return super.run(root, arguments, input, cancellation, timeout, onLine)
            }
        }
        val pr = PullRequest(1, "Whole PR", "", "me", "feature", "main", head, base, "open", false, "", "id", "acme/app")
        val files = listOf(ChangedFile("a.txt", null, "modified", 1, 1, "@@ -1 +1 @@\n-old\n+new"),
            ChangedFile("b.txt", null, "added", 1, 0, "@@ -0,0 +1 @@\n+second file"),
            ChangedFile("removed.txt", null, "removed", 0, 1, "@@ -1 +0,0 @@\n-deleted source"))
        val snapshot = ReviewSnapshot(pr, files, emptyList(), emptyList(), emptyList(), head)
        val ai = CopilotRunner(root, runner, root.resolve("receipt.json"), options = CopilotOptions(maxFiles = 1, maxFileCharacters = 1000), attachment = ReviewAttachment.read(attachmentPath))
        assertTrue(ai.review(snapshot, "me", Repository(root, "acme", "app"), Cancellation()) {}.isEmpty())
        assertEquals(3, prompts.size)
        val sent = prompts.flatMap { prompt ->
            assertContains(prompt, "ACME-123")
            files.forEach { assertContains(prompt, it.path) }
            assertFalse(prompt.contains("UNCOMMITTED CONTENT"))
            val overview = JsonParser.parseString(prompt.substringAfter("ALL_PR_CONTEXT:\n").substringBefore("\nREVIEW_BATCH")).asJsonObject
            assertTrue(overview.getAsJsonArray("allChangedFiles").all { !it.asJsonObject.has("patch") })
            val diffs = JsonParser.parseString(prompt.substringAfter("BATCH_DIFFS:\n").substringBefore("\nEXISTING THREADS")).asJsonArray
            assertEquals(1, diffs.size())
            JsonParser.parseString(prompt.substringAfter("REVIEW_BATCH (full published source):\n").substringBefore("\nBATCH_DIFFS:")).asJsonArray.map { it.asJsonObject }
        }
        assertEquals(files.map { it.path }, sent.map { it.str("path") })
        assertEquals(fullContent, sent.first().str("content"))
        assertEquals("deleted source\n", sent.last().str("content"))
        assertContains(ai.reviewCoverage, "3/3")
    }
    @Test fun `batch size never truncates an oversized file or omits later files`() {
        val files = (1..5).map { PublishedReviewFile("$it.kt", "x".repeat(it * 10), "head") }
        val batches = reviewBatches(files, 2, 25)
        assertEquals(files, batches.flatten())
        assertEquals(50, batches.last().single().content!!.length)
    }
    @Test fun `attachments are optional bounded and distinguish text from native documents`() {
        val text = root.resolve("task.md"); Files.writeString(text, "Requirements")
        assertEquals("Requirements", ReviewAttachment.read(text).text)
        val pdf = root.resolve("design.pdf"); Files.writeString(pdf, "%PDF-fixture")
        assertNull(ReviewAttachment.read(pdf).text)
        val binary = root.resolve("binary.dat"); Files.write(binary, byteArrayOf(1, 0, 2))
        assertFails { ReviewAttachment.read(binary) }
        val large = root.resolve("large.txt"); Files.writeString(large, "x".repeat(512 * 1024 + 1))
        assertFails { ReviewAttachment.read(large) }
        assertFails { ReviewAttachment.read(root.resolve("missing.md")) }
    }
}
