package dev.prostacked.core

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class ReviewFollowUpTest {
    @TempDir lateinit var temp: Path
    private lateinit var root: Path
    private lateinit var git: GitWorkspace
    private val repo get() = Repository(root, "acme", "app", "origin")
    private fun write(path: String, text: String) = Files.writeString(root.resolve(path), text)
    private fun commit(message: String): String {
        git.git("add", "-A"); git.git("-c", "commit.gpgsign=false", "commit", "-q", "-m", message); return git.head()
    }
    private val body = (1..12).joinToString("") { "line $it\n" }
    private lateinit var base: String
    private lateinit var reviewed: String

    @BeforeEach fun setup() {
        root = Files.createDirectories(temp.resolve("repo")); git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-q", "-b", "main"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        write("a.txt", body); write("b.txt", body); write("gone.txt", body); base = commit("base")
        git.git("switch", "-q", "-c", "feature")
        write("a.txt", body.replace("line 6\n", "bug a\n")); write("b.txt", body.replace("line 6\n", "bug b\n")); write("gone.txt", body.replace("line 6\n", "bug gone\n"))
        reviewed = commit("feature")
    }
    private fun snapshot(base: String = this.base, threads: List<ReviewThread> = emptyList()): ReviewSnapshot {
        val head = git.head()
        val files = git.git("diff", "--name-status", base, head).lines().map { line ->
            val (status, path) = line.split('\t')
            ChangedFile(path, null, mapOf("M" to "modified", "A" to "added", "D" to "removed").getValue(status), 1, 1,
                git.git("diff", base, head, "--", path).let { diff -> diff.indexOf("@@").takeIf { it >= 0 }?.let(diff::substring) })
        }
        val pr = PullRequest(1, "PR", "", "me", "feature", "main", head, base, "open", false, "", "id", "acme/app")
        return ReviewSnapshot(pr, files, threads, emptyList(), emptyList(), head)
    }
    private fun record(vararg findings: AiReviewFinding, uninspected: List<String> = emptyList()) = AiReviewRecord(reviewed, base, uninspected, findings.toList())
    private fun finding(id: String, path: String = "a.txt") = AiReviewFinding(id, LineAnchor(reviewed, path, DiffSide.RIGHT, 6, 6), "Problem $id")
    private fun draft(id: String, state: DraftState = DraftState.NEEDS_RECHECK, path: String = "a.txt") =
        ReviewDraft(id, "me", "acme/app", 1, DraftKind.INLINE, finding(id, path).anchor, body = "Problem $id", aiGenerated = true, state = state)
    private fun thread(id: String, resolved: Boolean = false, path: String = "a.txt", draft: String? = id) = ReviewThread("thread-$id", path, 6, 6, DiffSide.RIGHT, resolved, false,
        listOf(ReviewComment(1, "n", "me", "Problem $id" + draft?.let { "\n\n<!-- prostacked:$it -->" }.orEmpty(), "", ""), ReviewComment(2, "n2", "author", "Fixed!", "", "")))
    private fun changed(snapshot: ReviewSnapshot, record: AiReviewRecord = record()) = changedSinceReview(git, "origin", record, snapshot, Cancellation())

    @Test fun `only files with new PR changes count, even after a rebase onto a changed base`() {
        assertEquals(emptySet(), changed(snapshot()))
        write("a.txt", body.replace("line 6\n", "fixed a\n")); commit("address")
        assertEquals(setOf("a.txt"), changed(snapshot()))
        // Someone else's work lands in a file the PR also touches, moving its lines.
        git.git("switch", "-q", "main"); write("b.txt", "added on main\n$body"); write("other.txt", "main\n"); val newBase = commit("main work")
        git.git("switch", "-q", "feature"); git.git("-c", "commit.gpgsign=false", "rebase", "-q", "main")
        assertEquals(setOf("a.txt"), changed(snapshot(newBase)))
        write("new.txt", "new\n"); commit("new file")
        assertEquals(setOf("a.txt", "new.txt"), changed(snapshot(newBase)))
    }
    @Test fun `binary changes count and git diff settings don't matter`() {
        git.git("config", "diff.noprefix", "true"); git.git("config", "diff.context", "0")
        assertEquals(emptySet(), changed(snapshot()))
        Files.write(root.resolve("image.bin"), byteArrayOf(0, 1)); reviewed = commit("binary")
        val before = record()
        assertEquals(emptySet(), changed(snapshot(), before))
        Files.write(root.resolve("image.bin"), byteArrayOf(0, 2)); commit("binary again")
        assertEquals(setOf("image.bin"), changed(snapshot(), before))
    }
    @Test fun `a lost reviewed commit means everything is reviewed`() {
        val lost = record().copy(head = "0123456789012345678901234567890123456789")
        assertNull(changed(snapshot(), lost))
        assertEquals(3, ReviewFollowUp(lost, emptyList(), null).files(snapshot()).size)
        assertEquals(listOf("b.txt"), ReviewFollowUp(record(uninspected = listOf("b.txt")), emptyList(), emptySet()).files(snapshot()).map { it.path })
    }
    @Test fun `the state of a finding follows its draft and conversation`() {
        val ids = listOf("open", "resolved", "private", "deleted", "withdrawn")
        val states = earlierFindings(record(*ids.map { finding(it) }.toTypedArray()),
            listOf(draft("open", DraftState.PUBLISHED), draft("resolved", DraftState.PUBLISHED), draft("private").copy(body = "My wording"), draft("withdrawn", DraftState.PUBLISHED)),
            listOf(thread("open"), thread("resolved", resolved = true)))
        assertEquals(listOf(EarlierState.PUBLISHED, EarlierState.RESOLVED, EarlierState.PRIVATE, EarlierState.DISMISSED, EarlierState.DISMISSED), states.map { it.state })
        assertEquals("My wording", states[2].body)
        assertEquals(listOf("open", "private"), ReviewFollowUp(record(), states, emptySet()).toCheck.map { it.id })
    }
    @Test fun `addressed needs real code and unreported findings are never assumed fixed`() {
        Files.delete(root.resolve("gone.txt")); write("a.txt", body); write("a.txt", body.replace("line 6\n", "fixed a\n")); commit("address")
        val snapshot = snapshot()
        val findings = earlierFindings(record(*(1..7).map { finding("$it") }.toTypedArray()), (1..7).map { draft("$it") }, emptyList())
        val answer = """{"checks":[
            {"id":"1","status":"Addressed","explanation":"ok","path":"a.txt","line":6},
            {"id":"2","status":"Addressed","explanation":"ok","path":"missing.txt","line":6},
            {"id":"3","status":"Addressed","explanation":"ok","path":"a.txt","line":999},
            {"id":"4","status":"Addressed","explanation":"ok","path":"gone.txt","line":0},
            {"id":"5","status":"Not addressed","explanation":"still there","path":"b.txt","line":6,"endLine":6,"reply":"hidden"},
            {"id":"6","status":"Partly addressed","explanation":"half","path":"b.txt","line":"x"}]}"""
        val checks = findingChecks(git, snapshot, findings, com.google.gson.JsonParser.parseString(answer).asJsonObject, Cancellation())
        assertEquals(listOf(FindingStatus.ADDRESSED, FindingStatus.UNSURE, FindingStatus.UNSURE, FindingStatus.ADDRESSED,
            FindingStatus.NOT_ADDRESSED, FindingStatus.PARTLY, FindingStatus.UNSURE), checks.map { it.status })
        assertEquals("a.txt:6", checks[0].evidence); assertEquals("gone.txt (removed)", checks[3].evidence)
        assertContains(checks[1].explanation, "couldn't find the code")
        assertEquals("", checks[4].reply, "The author never saw a private finding, so there is nothing to reply to")
        // Unpublished findings move to the current lines, are marked, or are left alone. The text stays.
        val fixed = followUpDraft(draft("1"), checks[0]); assertTrue(fixed.addressed); assertEquals(DraftState.NEEDS_RECHECK, fixed.state)
        val moved = followUpDraft(draft("5").copy(addressed = true), checks[4])
        assertEquals(LineAnchor(git.head(), "b.txt", DiffSide.RIGHT, 6, 6), moved.anchor); assertEquals(DraftState.DRAFT, moved.state)
        assertEquals("Problem 5", moved.body); assertFalse(moved.addressed)
        assertEquals(draft("6").copy(createdAt = 1), followUpDraft(draft("6").copy(createdAt = 1), checks[5]))
        val edited = draft("1").copy(body = "Edited while the review ran"); assertEquals(edited, followUpDraft(edited, checks[0]))
        assertFails { findingChecks(git, snapshot, findings, com.google.gson.JsonObject(), Cancellation()) }
    }
    @Test fun `a follow-up checks earlier findings then reviews only changed files without repeats`() {
        write("a.txt", body.replace("line 6\n", "fixed a\n")); commit("address")
        val snapshot = snapshot(threads = listOf(thread("published"), thread("colleague", draft = null), thread("elsewhere", path = "b.txt", draft = null)))
        val record = record(finding("published"), finding("private", "b.txt"), finding("deleted"))
        val followUp = ReviewFollowUp(record, earlierFindings(record, listOf(draft("published", DraftState.PUBLISHED), draft("private", path = "b.txt")), snapshot.threads), changed(snapshot))
        val prompts = mutableListOf<String>()
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "copilot") return super.run(root, arguments, input, cancellation, timeout, onLine)
                prompts += input!!
                return CommandResult(0, if ("EARLIER_FINDINGS" in input) """{"checks":[{"id":"1","status":"Addressed","explanation":"Fixed","path":"a.txt","line":6},
                    {"id":"2","status":"Not addressed","explanation":"Still there","path":"b.txt","line":6,"endLine":6}]}"""
                else """{"summary":"S","inspectedFiles":["a.txt"],"findings":[{"path":"a.txt","side":"RIGHT","startLine":6,"endLine":6,"body":"New"}]}""", "")
            }
        }
        val ai = CopilotRunner(root, runner, temp.resolve("receipt.json"))
        assertEquals(listOf("New"), ai.review(snapshot, "me", repo, Cancellation(), followUp) {}.map { it.body })
        assertEquals(listOf(FindingStatus.ADDRESSED, FindingStatus.NOT_ADDRESSED), ai.findingChecks.map { it.status })
        assertEquals(2, prompts.size)
        val (check, review) = prompts
        assertContains(check, "Fixed!"); assertContains(check, "\"visibility\": \"private\""); assertFalse("Problem deleted" in check); assertFalse("prostacked:" in check)
        assertContains(review, "Problem colleague"); assertContains(review, "\"dismissed\""); assertContains(review, "Problem deleted")
        assertFalse("Problem elsewhere" in review); assertFalse("b.txt" in review); assertFalse("prostacked:" in review)
        assertContains(ai.reviewCoverage, "1/1 files changed since the last AI review"); assertContains(ai.reviewCoverage, "2 unchanged files were skipped")
        assertEquals("Already addressed", followUpAssessment(ai.findingChecks[0])!!.verdict); assertNull(followUpAssessment(ai.findingChecks[1]))
        // Nothing new: the earlier findings are still checked, but no review request is made.
        prompts.clear(); assertEquals(emptyList(), ai.review(snapshot, "me", repo, Cancellation(), followUp.copy(changed = emptySet())) {})
        assertEquals(1, prompts.size); assertContains(ai.reviewCoverage, "only the earlier findings were checked"); assertFalse("Not inspected" in ai.reviewCoverage)
    }
    @Test fun `history accumulates per account and survives an unreadable file`() {
        val history = AiReviewHistory(temp.resolve("history")); val pr = snapshot().pr
        assertNull(history.get("me", "acme/app", 1))
        history.record("me", pr, "acme/app", listOf("b.txt"), listOf(draft("1")))
        history.record("me", pr, "acme/app", emptyList(), listOf(draft("2")))
        val saved = assertNotNull(history.get("me", "acme/app", 1))
        assertEquals(listOf("1", "2"), saved.findings.map { it.id }); assertEquals(emptyList(), saved.uninspected); assertEquals(pr.headSha, saved.head)
        assertNull(history.get("someone", "acme/app", 1))
        Files.list(temp.resolve("history")).use { it.toList() }.forEach { Files.writeString(it, "{broken") }
        assertNull(history.get("me", "acme/app", 1))
    }
}
