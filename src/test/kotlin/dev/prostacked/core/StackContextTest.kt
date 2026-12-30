package dev.prostacked.core

import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class StackContextTest {
    @TempDir lateinit var temp: Path
    private val root get() = temp.resolve("clone")
    private lateinit var git: GitWorkspace
    private val repo get() = Repository(root, "acme", "app")
    private val stack = PrStack(4, "main", listOf(StackLayer("one", 1, "open"), StackLayer("two", 2, "open"), StackLayer("three", 3, "open"), StackLayer("four", null)))
    private val thread = ReviewThread("thread", "a.kt", 1, null, DiffSide.RIGHT, false, false, listOf(ReviewComment(10, "c", "reviewer", "Handle null", "", "")))

    private fun commit(file: String, text: String): String {
        Files.writeString(root.resolve(file), text); git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", file); return git.head()
    }
    private fun pull(number: Int, head: String, sha: String) = PullRequest(number, head, "", "alex", head, "main", sha, "base", "open", false, "", "", "acme/app")

    /** Two is checked out. One moved on after two branched, three fixes a.kt and exists only on the remote, four is local. */
    private fun fixture(): Pair<ReviewSnapshot, List<PullRequest>> {
        Files.createDirectory(root); git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "main"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        commit("base.kt", "base\n")
        git.git("switch", "-c", "one"); commit("one.kt", "one\n")
        git.git("switch", "-c", "two"); val two = commit("a.kt", "risky()\n")
        git.git("switch", "-c", "three"); val three = commit("a.kt", "safe()\nmore()\n")
        git.git("switch", "-c", "four"); commit("four.kt", "four\n")
        git.git("switch", "one"); val one = commit("late.kt", "late\n")
        val remote = temp.resolve("remote.git"); git.git("init", "--bare", remote.toString()); git.git("remote", "add", "origin", remote.toString())
        git.git("push", "origin", "main", "one", "two", "three", "three:refs/pull/3/head")
        git.git("switch", "two")
        val pulls = listOf(pull(1, "one", one), pull(2, "two", two), pull(3, "three", three))
        return ReviewSnapshot(pulls[1], listOf(ChangedFile("a.kt", null, "added", 1, 0, null)), listOf(thread), emptyList(), emptyList(), two) to pulls
    }
    private fun load(snapshot: ReviewSnapshot, pulls: List<PullRequest>) = loadStackContext(git, repo, stack, snapshot.pr, pulls, Cancellation())!!
    private fun analyze(snapshot: ReviewSnapshot, context: StackContext, answer: String, provider: AiProvider = AiProvider.CODEX, inspect: (String) -> Unit = {}): Assessment {
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() == "git") return super.run(root, arguments, input, cancellation, timeout, onLine)
                inspect(input!!)
                return CommandResult(0, if (provider == AiProvider.GEMINI) objectOf("type" to "message", "role" to "assistant", "content" to answer).toString()
                    else objectOf("type" to "item.completed", "item" to objectOf("type" to "agent_message", "text" to answer)).toString(), "")
            }
        }
        return CopilotRunner(root, runner, temp.resolve("receipt.json"), provider = provider, stack = context).analyze(snapshot, thread, Cancellation()) {}
    }
    private fun answer(verdict: String, branch: String, path: String = "a.kt", line: Int = 1) =
        """{"verdict":"$verdict","explanation":"Reason","evidence":["a.kt:1"],"layer":{"branch":"$branch","path":"$path","line":$line}}"""

    @Test fun `other layers are pinned and described without switching branches`() {
        val (snapshot, pulls) = fixture(); val context = load(snapshot, pulls)
        assertEquals(listOf("one", "three", "four"), context.layers.map { it.branch })
        val (one, three, four) = context.layers
        assertEquals(listOf(false, true, true), context.layers.map { it.above })
        assertFalse(one.inCheckout, "Two was not rebased onto the newer one"); assertEquals(setOf("one.kt", "late.kt"), one.files.toSet())
        assertEquals(listOf("a.kt"), three.files); assertFalse(three.unpublished)
        assertEquals(listOf("four.kt"), four.files); assertTrue(four.unpublished)
        assertEquals("three", context.describe("a.kt").getAsJsonArray("otherLayers")[0].asJsonObject.str("branch"), "The layer touching the file comes first")
        assertEquals("two", git.branch())
    }
    @Test fun `a missing layer is fetched without moving the branches push relies on`() {
        val (snapshot, pulls) = fixture()
        git.git("branch", "-D", "three", "four"); git.git("update-ref", "-d", "refs/remotes/origin/three")
        git.git("reflog", "expire", "--expire=now", "--all"); git.git("gc", "--prune=now", "--quiet")
        assertNotEquals(0, git.runner.run(root, listOf("git", "cat-file", "-e", pulls[2].headSha)).code)
        val refs = git.git("for-each-ref")
        val context = load(snapshot, pulls)
        assertEquals(pulls[2].headSha, context.layers[1].commit)
        assertEquals(refs, git.git("for-each-ref"), "Remote-tracking branches must not move")
        assertEquals(listOf("four: its commits aren't available locally or from origin"), context.unchecked)
        assertEquals(context.unchecked, analyze(snapshot, context, """{"verdict":"Recommended fix","explanation":"R","evidence":[]}""").uncheckedLayers)
    }
    @Test fun `a local branch that is only behind uses the newer published commit`() {
        val (snapshot, pulls) = fixture()
        git.git("branch", "-f", "three", "three~1")
        val three = load(snapshot, pulls).layers[1]
        assertEquals(pulls[2].headSha, three.commit); assertFalse(three.unpublished)
    }
    @Test fun `findings name the layer and say what to do`() {
        val (snapshot, pulls) = fixture(); val context = load(snapshot, pulls)
        val above = analyze(snapshot, context, answer(FIXED_IN_LAYER, "three", line = 2)) { prompt ->
            listOf(pulls[2].headSha, "git show <commit>:<path>", "Never switch branches", "changesCommentedFile").forEach { assertContains(prompt, it) }
            assertFalse("safe()" in prompt, "Providers with Git read the code themselves")
        }
        assertEquals("Fixed in a layer above", above.verdict); assertContains(above.layer!!.nextStep, "merges before PR #3 (three)")
        val below = analyze(snapshot, context, answer(FIXED_IN_LAYER, "one", "late.kt"))
        assertEquals("Fixed in a layer below", below.verdict); assertContains(below.layer!!.nextStep, "Rebase this layer")
        val origin = analyze(snapshot, context, answer(BELONGS_IN_LAYER, "one", "one.kt"))
        assertEquals(BELONGS_IN_LAYER, origin.verdict); assertFalse(origin.layer!!.fixed)
    }
    @Test fun `claims without real code are not presented as fixed`() {
        val (snapshot, pulls) = fixture(); val context = load(snapshot, pulls)
        for (claim in listOf(answer(FIXED_IN_LAYER, "missing"), answer(FIXED_IN_LAYER, "three", "gone.kt"), answer(FIXED_IN_LAYER, "three", line = 99),
            """{"verdict":"$FIXED_IN_LAYER","explanation":"Reason","evidence":[]}""")) {
            val result = analyze(snapshot, context, claim)
            assertEquals("Needs context", result.verdict); assertNull(result.layer); assertContains(result.explanation, "couldn't find the code")
        }
    }
    @Test fun `a fix the branch already contains counts as addressed here`() {
        val (snapshot, pulls) = fixture()
        git.git("branch", "-f", "one", "two~1")
        val context = loadStackContext(git, repo, stack, snapshot.pr, pulls.map { if (it.number == 1) it.copy(headSha = git.git("rev-parse", "one")) else it }, Cancellation())!!
        assertTrue(context.layers[0].inCheckout)
        assertEquals("Already addressed", analyze(snapshot, context, answer(FIXED_IN_LAYER, "one", "one.kt")).verdict)
    }
    @Test fun `Gemini gets the layer changes because it cannot run Git`() {
        val (snapshot, pulls) = fixture()
        analyze(snapshot, load(snapshot, pulls), answer(FIXED_IN_LAYER, "three"), AiProvider.GEMINI) { prompt ->
            assertContains(prompt, "LAYER three CHANGES TO a.kt"); assertContains(prompt, "+safe()"); assertFalse("git show <commit>" in prompt)
        }
    }
    @Test fun `a fix session checks other layers first and can report one instead of editing`() {
        val (snapshot, pulls) = fixture(); val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        fun command(context: StackContext?) = CopilotRunner(root, ProcessRunner { mapOf("codex" to java) }, temp.resolve("sessions/receipt.json"),
            provider = AiProvider.CODEX, stack = context).prepareTerminalFix(snapshot, thread, Cancellation())
        val command = command(load(snapshot, pulls)); val prompt = command.arguments.last()
        assertContains(prompt, "BEFORE editing"); assertContains(prompt, "Never edit another layer")
        val file = JsonParser.parseString(Files.readString(command.completionFile!!.resolveSibling("review-context.json"))).asJsonObject
        assertEquals("three", file.child("stack").getAsJsonArray("otherLayers")[0].asJsonObject.str("branch"))
        assertFalse("fixedInLayer" in command(null).arguments.last(), "PRs outside a stack are unchanged")
        val receipt = temp.resolve("receipt.json")
        Files.writeString(receipt, """{"status":"completed","summary":"In three","files":[],"fixedInLayer":"three"}""")
        assertEquals("three", terminalFixSummary(receipt)!!.fixedInLayer)
        Files.writeString(receipt, """{"status":"completed","summary":"Edited","files":["a.kt"],"fixedInLayer":"three"}""")
        assertNull(terminalFixSummary(receipt)!!.fixedInLayer, "A session that edited files made a fix here")
    }
}
