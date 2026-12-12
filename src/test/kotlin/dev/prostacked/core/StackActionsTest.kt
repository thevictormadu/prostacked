package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class StackActionsTest {
    @TempDir lateinit var temp: Path
    private val stack = PrStack(4, "main", listOf(StackLayer("one", 1, "open"), StackLayer("two", 2, "open")))
    private fun setup(): Pair<Repository, GitWorkspace> {
        val root = Files.createDirectory(temp.resolve("clone")); val git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "main"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(root.resolve("file.txt"), "base\n"); git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "base")
        for (branch in listOf("one", "two")) {
            git.git("switch", "-c", branch); Files.writeString(root.resolve("file.txt"), "$branch\n")
            git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", branch)
        }
        val remote = temp.resolve("remote.git")
        git.git("init", "--bare", remote.toString()); git.git("remote", "add", "origin", remote.toString()); git.git("push", "origin", "main", "one", "two")
        return Repository(root, "acme", "app") to git
    }
    private class Cli(val git: GitWorkspace, val stack: PrStack) : ProcessRunner() {
        val writes = mutableListOf<List<String>>()
        var submitted = false
        var failSubmit = false
        var refuseSubmit = false
        var wrongStack = false
        var queued = false
        var failReadyNumber: Int? = null
        var changedPull = false
        val drafts = mutableMapOf(1 to true, 2 to false, 3 to true)
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
            cancellation.check()
            if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
            if (arguments.take(3) == listOf("gh", "stack", "view")) return CommandResult(0, json.toJson(objectOf(
                "trunk" to if (wrongStack) "different" else stack.base,
                "branches" to stack.layers.mapIndexed { i, layer -> objectOf("name" to layer.branch, "isQueued" to queued,
                    "pr" to (layer.pr ?: if (submitted) i + 1 else null)?.let { objectOf("number" to it) }) })), "")
            if (arguments.take(2) == listOf("gh", "api")) {
                val number = arguments.first { it.startsWith("repos/") }.substringAfterLast('/').toInt()
                val layer = stack.layers[number - 1]
                val sha = if (changedPull) "changed" else git.git("rev-parse", layer.branch)
                return CommandResult(0, json.toJson(objectOf("state" to "open", "draft" to drafts[number], "head" to objectOf(
                    "ref" to layer.branch, "sha" to sha, "repo" to objectOf("full_name" to "acme/app")))), "")
            }
            writes.add(arguments)
            if (arguments.take(3) == listOf("gh", "stack", "submit")) {
                if (refuseSubmit) return CommandResult(0, "", "Refusing to push diverged branches")
                if (failSubmit) return CommandResult(1, "", "push rejected")
                submitted = true
            }
            if (arguments.take(3) == listOf("gh", "pr", "ready")) {
                val number = arguments[3].toInt()
                if (number == failReadyNumber) return CommandResult(1, "", "permission denied")
                drafts[number] = "--undo" in arguments
            }
            return CommandResult(0, "done", "")
        }
    }
    @Test fun `push submits once then applies mixed readiness to the exact PR numbers including new PRs`() {
        val (repo, git) = setup(); git.git("branch", "three")
        val extended = stack.copy(layers = stack.layers + StackLayer("three", null))
        val cli = Cli(git, extended); val progress = mutableListOf<String>()
        val result = StackSubmission(repo, cli).submit(extended, mapOf("one" to true, "two" to false, "three" to true), Cancellation(), progress::add)
        assertTrue(result.warnings.isEmpty())
        assertEquals(stackSubmitCommand("origin"), cli.writes.first())
        assertEquals(listOf(stackReadyCommand(repo.slug, 1, true), stackReadyCommand(repo.slug, 2, false), stackReadyCommand(repo.slug, 3, true)), cli.writes.drop(1))
        assertEquals(mapOf(1 to false, 2 to true, 3 to false), cli.drafts)
        assertEquals("two", git.branch()); assertTrue(progress.contains(displayStackCommand(stackReadyCommand(repo.slug, 3, true))))
    }
    @Test fun `unchanged review states do not generate redundant ready commands`() {
        val (repo, git) = setup(); val cli = Cli(git, stack)
        StackSubmission(repo, cli).submit(stack, mapOf("one" to false, "two" to true), Cancellation())
        assertEquals(listOf(stackSubmitCommand("origin")), cli.writes)
    }
    @Test fun `failed submission stops before readiness mutations and wrong or queued stack stops before submission`() {
        val (repo, git) = setup(); val cli = Cli(git, stack)
        val desired = mapOf("one" to true, "two" to true)
        cli.wrongStack = true; assertFails { StackSubmission(repo, cli).submit(stack, desired, Cancellation()) }; assertTrue(cli.writes.isEmpty())
        cli.wrongStack = false; cli.queued = true
        assertFails { StackSubmission(repo, cli).submit(stack, desired, Cancellation()) }; assertTrue(cli.writes.isEmpty())
        cli.queued = false; cli.failSubmit = true
        assertFails { StackSubmission(repo, cli).submit(stack, desired, Cancellation()) }
        assertEquals(listOf(stackSubmitCommand("origin")), cli.writes)
    }
    @Test fun `partial readiness failure is reported without claiming the requested state was applied`() {
        val (repo, git) = setup(); val cli = Cli(git, stack).apply { failReadyNumber = 1 }
        val result = StackSubmission(repo, cli).submit(stack, mapOf("one" to true, "two" to false), Cancellation())
        assertTrue(result.warnings.single().contains("PR #1")); assertEquals(true, cli.drafts[1]); assertEquals(true, cli.drafts[2])
    }
    @Test fun `exit zero refusal prevents readiness changes`() {
        val (repo, git) = setup(); val cli = Cli(git, stack).apply { refuseSubmit = true }
        assertFailsWith<StackCommandDeclined> {
            StackSubmission(repo, cli).submit(stack, mapOf("one" to true, "two" to false), Cancellation())
        }
        assertEquals(listOf(stackSubmitCommand("origin")), cli.writes)
        assertEquals(true, cli.drafts[1]); assertEquals(false, cli.drafts[2])
    }
    @Test fun `cancelled unstack retains completed actions without claiming success`() {
        val (repo, git) = setup(); val cli = Cli(git, stack); val engine = StackRemoval(repo, cli)
        val preview = engine.prepare(stack, Cancellation()); val token = Cancellation()
        val result = engine.execute(preview, StackRemovalOptions(closePulls = true), token) { line ->
            if (line.contains("gh pr close")) token.cancel()
        }
        assertTrue(result.cancelled); assertTrue(result.unstacked)
        assertEquals(1, result.completed.size)
        assertTrue(result.error.orEmpty().contains("partial changes"))
        assertEquals(listOf(listOf("gh", "stack", "unstack")), cli.writes)
    }
    @Test fun `default unstack keeps PRs and all branches`() {
        val (repo, git) = setup(); val cli = Cli(git, stack); val engine = StackRemoval(repo, cli)
        val preview = engine.prepare(stack, Cancellation()); val before = git.branches()
        val result = engine.execute(preview, StackRemovalOptions(), Cancellation())
        assertNull(result.error); assertTrue(result.unstacked)
        assertEquals(listOf(listOf("gh", "stack", "unstack")), cli.writes)
        assertEquals(before, git.branches()); assertEquals("two", git.branch())
        assertTrue(git.git("ls-remote", "origin", "refs/heads/one").isNotEmpty())
    }
    @Test fun `explicit cleanup closes PRs with literal comment then deletes only layer branches and checks out base`() {
        val (repo, git) = setup(); val cli = Cli(git, stack); val engine = StackRemoval(repo, cli)
        val preview = engine.prepare(stack, Cancellation()); val comment = "Closing this stack: `literal` $" + "(not a command)"
        val result = engine.execute(preview, StackRemovalOptions(closePulls = true, comment = comment, deleteRemote = true, deleteLocal = true), Cancellation())
        assertNull(result.error); assertTrue(result.unstacked); assertEquals("main", git.branch()); assertEquals(listOf("main"), git.branches())
        assertTrue(git.git("ls-remote", "origin", "refs/heads/one", "refs/heads/two").isEmpty())
        assertTrue(git.git("ls-remote", "origin", "refs/heads/main").isNotEmpty())
        assertEquals(listOf(2, 1), cli.writes.filter { it.take(3) == listOf("gh", "pr", "close") }.map { it[3].toInt() })
        assertTrue(cli.writes.filter { it.take(3) == listOf("gh", "pr", "close") }.all { it.last() == comment })
    }
    @Test fun `remote branch updates reject atomic deletion and stop subsequent local deletion`() {
        val (repo, git) = setup(); val cli = Cli(git, stack); val engine = StackRemoval(repo, cli)
        val preview = engine.prepare(stack, Cancellation())
        git.git("--git-dir", temp.resolve("remote.git").toString(), "update-ref", "refs/heads/one", git.git("rev-parse", "two"))
        val result = engine.execute(preview, StackRemovalOptions(deleteRemote = true, deleteLocal = true), Cancellation())
        assertTrue(result.unstacked); assertNotNull(result.error); assertTrue(result.error.contains("Remaining actions were not run"))
        assertEquals("two", git.branch()); assertEquals(3, git.branches().size)
        assertTrue(git.git("ls-remote", "origin", "refs/heads/two").isNotEmpty())
    }
    @Test fun `changed local branches or PR heads block cleanup before unstacking`() {
        val (repo, git) = setup(); val cli = Cli(git, stack); val engine = StackRemoval(repo, cli)
        val preview = engine.prepare(stack, Cancellation())
        cli.changedPull = true
        assertNotNull(engine.execute(preview, StackRemovalOptions(closePulls = true), Cancellation()).error); assertTrue(cli.writes.isEmpty())
        cli.changedPull = false; git.git("branch", "-f", "one", "main")
        assertNotNull(engine.execute(preview, StackRemovalOptions(deleteLocal = true), Cancellation()).error); assertTrue(cli.writes.isEmpty())
    }
}
