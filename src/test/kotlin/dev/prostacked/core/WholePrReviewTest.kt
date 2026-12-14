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
    @Test fun `every changed file is assigned using revision and reference pointers without source dumps`() {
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
                if (arguments.first() == "copilot") {
                    prompts.add(input!!)
                    val path = listOf("a.txt", "b.txt", "removed.txt")[prompts.size - 1]
                    return CommandResult(0, "{\"summary\":\"Updates $path\",\"inspectedFiles\":[\"$path\"],\"findings\":[]}", "")
                }
                return super.run(root, arguments, input, cancellation, timeout, onLine)
            }
        }
        val pr = PullRequest(1, "Whole PR", "", "me", "feature", "main", head, base, "open", false, "", "id", "acme/app")
        val files = listOf(ChangedFile("a.txt", null, "modified", 1, 1, "@@ -1 +1 @@\n-old\n+new"),
            ChangedFile("b.txt", null, "added", 1, 0, "@@ -0,0 +1 @@\n+second file"),
            ChangedFile("removed.txt", null, "removed", 0, 1, "@@ -1 +0,0 @@\n-deleted source"))
        val snapshot = ReviewSnapshot(pr, files, emptyList(), emptyList(), emptyList(), head)
        val ai = CopilotRunner(root, runner, root.resolve("receipt.json"), options = CopilotOptions(maxFiles = 1, maxFileCharacters = 1000), attachment = ReviewAttachment.read(attachmentPath), strictScope = true)
        assertTrue(ai.review(snapshot, "me", Repository(root, "acme", "app"), Cancellation()) {}.isEmpty())
        assertEquals(3, prompts.size)
        prompts.forEachIndexed { index, prompt ->
            assertContains(prompt, attachmentPath.toString())
            assertContains(prompt, "STRICT SCOPE REVIEW ENABLED")
            assertContains(prompt, files[index].path)
            assertContains(prompt, head); assertContains(prompt, base)
            assertFalse(prompt.contains("UNCOMMITTED CONTENT"))
            assertFalse(prompt.contains("FULL_START"))
            assertFalse(prompt.contains("deleted source"))
            assertFalse(prompt.contains("ACME-123"))
            assertTrue(prompt.length < 12000)
        }
        assertContains(ai.reviewCoverage, "3/3")
        assertContains(ai.reviewSummary, "Updates a.txt")
        assertContains(ai.reviewSummary, "Updates removed.txt")
    }
    @Test fun `partial coverage retries only skipped files once and reports persistent gaps`() {
        val git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "feature")
        git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(root.resolve("a.txt"), "content")
        git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "fixture")
        val head = git.head()
        for (finish in listOf(true, false)) {
            val assignments = mutableListOf<List<String>>()
            val runner = object : ProcessRunner() {
                override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                    if (arguments.first() == "copilot") {
                        val metadata = JsonParser.parseString(input!!.substring(input.lastIndexOf("\n{") + 1)).asJsonObject
                        val paths = metadata.items("assignedFiles").map { it.str("path") }
                        assignments.add(paths)
                        val inspected = if (assignments.size == 1) listOf("a.txt")
                            else if (finish || paths.single() == "b.txt") paths else emptyList()
                        return CommandResult(0, json.toJson(objectOf("inspectedFiles" to (inspected + listOf("context/helper.kt", "../outside.kt") + if (assignments.size == 2) listOf("c.txt") else emptyList()), "findings" to emptyList<String>())), "")
                    }
                    return super.run(root, arguments, input, cancellation, timeout, onLine)
                }
            }
            val pr = PullRequest(1, "Review", "", "me", "feature", "main", head, head, "open", false, "", "id", "acme/app")
            val files = listOf("a.txt", "b.txt", "c.txt").map { ChangedFile(it, null, "modified", 1, 1, null) }
            val ai = CopilotRunner(root, runner, root.resolve("receipt.json"), options = CopilotOptions(maxFiles = 10))
            ai.review(ReviewSnapshot(pr, files, emptyList(), emptyList(), emptyList(), head), "me", Repository(root, "acme", "app"), Cancellation()) {}
            assertEquals(listOf(listOf("a.txt", "b.txt", "c.txt"), listOf("b.txt"), listOf("c.txt")), assignments)
            assertContains(ai.reviewCoverage, if (finish) "3/3" else "2/3")
            assertEquals(!finish, ai.reviewCoverage.contains("Not inspected: c.txt"))
        }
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
