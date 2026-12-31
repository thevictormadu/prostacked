package dev.prostacked.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class ReviewConversationsTest {
    @TempDir lateinit var temp: Path
    private lateinit var root: Path
    private lateinit var git: GitWorkspace
    private val repo get() = Repository(root, "acme", "app", "origin")
    private val body = (1..12).joinToString("") { "line $it\n" }
    private lateinit var base: String

    @BeforeEach fun setup() {
        root = Files.createDirectories(temp.resolve("repo")); git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-q", "-b", "main"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        fun commit(message: String): String { git.git("add", "-A"); git.git("-c", "commit.gpgsign=false", "commit", "-q", "-m", message); return git.head() }
        listOf("a.txt", "b.txt", "gone.txt").forEach { Files.writeString(root.resolve(it), body) }; base = commit("base")
        git.git("switch", "-q", "-c", "feature")
        listOf("a.txt", "b.txt").forEach { Files.writeString(root.resolve(it), body.replace("line 6\n", "changed\n")) }
        Files.delete(root.resolve("gone.txt")); commit("feature")
    }
    private fun snapshot(threads: List<ReviewThread> = emptyList(), author: String = "author"): ReviewSnapshot {
        val head = git.head()
        val files = git.git("diff", "--name-status", base, head).lines().map { line ->
            val (status, path) = line.split('\t')
            ChangedFile(path, null, mapOf("M" to "modified", "D" to "removed").getValue(status), 1, 1, git.git("diff", base, head, "--", path).let { it.substring(it.indexOf("@@")) })
        }
        return ReviewSnapshot(PullRequest(1, "PR", "", author, "feature", "main", head, base, "open", false, "", "id", "acme/app"),
            files, threads, listOf(ReviewComment(9, "g", "sam", "General point", "", "")), emptyList(), head)
    }
    private fun thread(id: String, vararg replies: Pair<String, String>, author: String = "me", resolved: Boolean = false, path: String = "a.txt", line: Int? = 6) =
        ReviewThread(id, path, line, line, DiffSide.RIGHT, resolved, line == null, (listOf(author to "Problem $id\n\n<!-- prostacked:x-$id -->") + replies)
            .mapIndexed { index, (who, text) -> ReviewComment(index + 1L, "n$index", who, text, "", "") })
    private fun parse(text: String): JsonObject = JsonParser.parseString(text).asJsonObject
    private fun check(threads: List<ReviewThread>, answer: String, author: String = "author") =
        commentChecks(git, snapshot(threads, author), "me", threads, parse(answer), Cancellation())

    @Test fun `addressed needs real code and unreported comments are never assumed fixed`() {
        val checks = check((1..8).map { thread("$it", line = if (it == 1) null else 6) }, """{"checks":[
            {"id":"1","status":"Addressed","explanation":"ok","path":"a.txt","line":6},
            {"id":"2","status":"Addressed","explanation":"ok","path":"missing.txt","line":6},
            {"id":"3","status":"Addressed","explanation":"ok","path":"a.txt","line":999},
            {"id":"4","status":"Addressed","explanation":"ok","path":"gone.txt","line":0},
            {"id":"5","status":"Can’t tell","explanation":"no evidence"},
            {"id":"6","status":"No change needed","explanation":"praise"},
            {"id":"7","status":"Marked resolved, but still there","explanation":"not a valid answer here"}]}""")
        assertEquals(listOf(CommentStatus.ADDRESSED, CommentStatus.UNSURE, CommentStatus.UNSURE, CommentStatus.ADDRESSED,
            CommentStatus.UNSURE, CommentStatus.NO_CHANGE, CommentStatus.UNSURE, CommentStatus.UNSURE), checks.map { it.status })
        assertEquals("a.txt:6", checks[0].evidence); assertEquals("gone.txt (removed)", checks[3].evidence)
        assertContains(checks[1].explanation, "couldn't find the code")
        assertEquals("Addressed", checks[0].assessment().verdict)
        assertFails { check(listOf(thread("1")), "{}") }
    }
    @Test fun `replies are only drafted in the user's own conversations when there is something to answer`() {
        fun reply(thread: ReviewThread, status: String = "Not addressed", author: String = "author") =
            check(listOf(thread), """{"checks":[{"id":"1","status":"$status","explanation":"e","path":"a.txt","line":6,"reply":"Still missing"}]}""", author).single().reply
        assertEquals("Still missing", reply(thread("1", "author" to "Fixed!")))
        assertEquals("Still missing", reply(thread("1"), "Partly addressed"))
        assertEquals("", reply(thread("1")), "Nobody answered, so there is nothing to respond to")
        assertEquals("", reply(thread("1", "author" to "Fixed!", "me" to "Not yet")))
        assertEquals("", reply(thread("1", "author" to "Fixed!", author = "colleague")))
        assertEquals("", reply(thread("1", "colleague" to "Hm"), author = "me"), "The PR is the user's own")
        assertEquals("", reply(thread("1", "author" to "Fixed!"), "Addressed"))
    }
    @Test fun `a resolved conversation is settled unless existing code proves otherwise`() {
        val snapshot = snapshot(listOf(thread("open"), thread("done", "author" to "Fixed!", resolved = true), thread("other", resolved = true, path = "b.txt")))
        val points = ReviewedPoints(snapshot, emptyList(), snapshot.files.filter { it.path == "a.txt" })
        fun claims(vararg items: String) = points.stillPresent(git, parse("""{"stillPresent":[${items.joinToString()}]}"""), Cancellation())
        val found = claims("""{"id":"1","explanation":"Still there","path":"a.txt","line":6}""").single()
        assertEquals("done", found.thread.id); assertEquals(CommentStatus.STILL_THERE, found.status); assertEquals("", found.reply)
        assertEquals(emptyList(), claims("""{"id":"1","explanation":"x","path":"a.txt","line":99}""", """{"id":"2","explanation":"x","path":"a.txt","line":6}""",
            """{"id":"0","explanation":"x","path":"a.txt","line":6}""", """{"id":"1","path":"a.txt","line":6}""", "7"))
        assertEquals(emptyList(), points.stillPresent(git, JsonObject(), Cancellation()))
    }
    @Test fun `every review checks open comments and never repeats what was said`() {
        val snapshot = snapshot(listOf(thread("mine", "author" to "Fixed!"), thread("colleague", author = "alex", path = "b.txt"), thread("settled", resolved = true)))
        val draft = ReviewDraft("d", "me", "acme/app", 1, DraftKind.INLINE, LineAnchor(git.head(), "a.txt", DiffSide.RIGHT, 6, 6), body = "Private point")
        val prompts = mutableListOf<String>()
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "copilot") return super.run(root, arguments, input, cancellation, timeout, onLine)
                prompts += input!!
                return CommandResult(0, if ("UNRESOLVED_COMMENTS" in input) """{"checks":[{"id":"1","status":"Not addressed","explanation":"No","path":"a.txt","line":6,"reply":"Not yet"},
                    {"id":"2","status":"Addressed","explanation":"Yes","path":"b.txt","line":6}]}"""
                else """{"summary":"S","inspectedFiles":["a.txt","b.txt","gone.txt"],"stillPresent":[{"id":"1","explanation":"Still","path":"a.txt","line":6}],
                    "findings":[{"path":"a.txt","side":"RIGHT","startLine":6,"endLine":6,"body":"New"}]}""", "")
            }
        }
        val ai = CopilotRunner(root, runner, temp.resolve("receipt.json"))
        assertEquals(listOf("New"), ai.review(snapshot, "me", repo, Cancellation(), listOf(draft)) {}.map { it.body })
        assertEquals(listOf("mine" to CommentStatus.NOT_ADDRESSED, "colleague" to CommentStatus.ADDRESSED, "settled" to CommentStatus.STILL_THERE),
            ai.commentChecks.map { it.thread.id to it.status })
        assertEquals("Not yet", ai.commentChecks[0].reply)
        val (check, review) = prompts.also { assertEquals(2, it.size) }
        assertContains(check, "Fixed!"); assertContains(check, "Problem colleague"); assertFalse("Problem settled" in check); assertFalse("Private point" in check)
        listOf("Problem mine", "Problem colleague", "Problem settled", "Private point", "General point").forEach { assertContains(review, it) }
        prompts.forEach { assertFalse("prostacked:" in it) }
        assertContains(ai.reviewCoverage, "3/3 changed files"); assertContains(ai.reviewCoverage, "Checked 2 unresolved comments")
        // A PR nobody commented on costs no extra request.
        prompts.clear(); ai.review(snapshot.copy(threads = emptyList(), conversation = emptyList()), "me", repo, Cancellation()) {}
        assertFalse("ALREADY_RAISED" in prompts.single()); assertEquals(emptyList(), ai.commentChecks)
    }
}
