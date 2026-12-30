package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class StackWorkflowTest {
    @TempDir lateinit var temp: Path
    private fun repo(): GitWorkspace = GitWorkspace(temp, ProcessRunner()).also {
        it.git("init", "-b", "main"); it.git("config", "user.email", "test@example.invalid"); it.git("config", "user.name", "Test")
        Files.writeString(temp.resolve("file.txt"), "base\n"); it.git("add", "."); it.git("-c", "commit.gpgsign=false", "commit", "-m", "base")
        it.git("branch", "one"); it.git("branch", "two")
    }
    private val stack = PrStack(4, "main", listOf(StackLayer("one", 1), StackLayer("two", 2)))
    private fun fake(actual: PrStack = stack, commands: MutableList<List<String>> = mutableListOf()) = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
            cancellation.check()
            if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
            commands.add(arguments)
            return if (arguments.take(3) == listOf("gh", "stack", "view")) CommandResult(0,
                json.toJson(objectOf("trunk" to actual.base, "branches" to actual.layers.map { mapOf("name" to it.branch) })), "")
            else if (arguments.take(2) == listOf("gh", "api") && "graphql" in arguments) CommandResult(1, "", "unavailable")
            else CommandResult(0, "ok", "")
        }
    }
    @Test fun `rebase modes preserve exact CLI scopes and sync defaults to keeping branches`() {
        assertEquals(listOf("rebase", "--remote", "origin"), stackOperationArguments("rebase", "origin"))
        listOf(StackRebaseMode.UPSTACK to "--upstack", StackRebaseMode.DOWNSTACK to "--downstack", StackRebaseMode.LAYERS to "--no-trunk").forEach { (mode, flag) ->
            assertEquals(listOf("rebase", "--remote", "upstream", flag), stackOperationArguments("rebase", "upstream", mode))
        }
        assertEquals(listOf("sync", "--remote", "origin"), stackOperationArguments("sync", "origin"))
        assertEquals(listOf("unstack", "--local"), stackOperationArguments("unstack-local", "origin"))
        assertFails { stackOperationArguments("arbitrary", "origin") }
    }
    @Test fun `sync pruning rechecks the preview and refuses unpublished commits`() {
        val git = repo()
        git.git("switch", "two")
        val published = git.head()
        val repository = Repository(temp, "acme", "app")
        val commands = mutableListOf<List<String>>()
        var firstState = "MERGED"
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                             timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
                return when (arguments[2]) {
                    "view" -> CommandResult(0, """{"trunk":"main","branches":[
                        {"name":"one","pr":{"number":1}},{"name":"two","pr":{"number":2}}]}""", "")
                    "sync" -> { commands.add(arguments); CommandResult(0, "synced", "") }
                    else -> error("Unexpected command $arguments")
                }
            }
        }
        val api = object : GitHubGateway(temp, runner) {
            override fun api(endpoint: String, method: String, body: com.google.gson.JsonObject?) =
                objectOf("data" to objectOf("repository" to objectOf(
                    "pr1" to objectOf("headRefName" to "one", "headRefOid" to published, "state" to firstState),
                    "pr2" to objectOf("headRefName" to "two", "headRefOid" to published, "state" to "OPEN"))))
        }
        val gateway = StackGateway(repository, runner, api)
        val token = Cancellation()
        val preview = gateway.prunePreview(stack, token)
        assertEquals(mapOf("one" to published), preview.heads)
        gateway.operation("sync", token, stack = stack, prune = preview)
        assertEquals(listOf("gh", "stack", "sync", "--remote", "origin", "--prune"), commands.single())
        assertFails { gateway.operation("rebase", token, stack = stack, prune = preview) }
        firstState = "OPEN"
        assertFails { gateway.operation("sync", token, stack = stack, prune = preview) }
        firstState = "MERGED"
        git.git("switch", "one")
        assertFalse(gateway.prunePreview(stack, token).allowed)
        git.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "unpublished")
        git.git("switch", "two")
        assertContains(gateway.prunePreview(stack, token).blocker.orEmpty(), "unpublished")
        assertFails { gateway.operation("sync", token, stack = stack, prune = preview) }
        assertEquals(1, commands.size)
        gateway.operation("sync", token, stack = stack)
        assertFalse("--prune" in commands.last())
    }

    @Test fun `plans accept explicitly new branches but reject duplicates invalid refs and inverted ancestry`() {
        val git = repo()
        validateStackPlan(git, "main", listOf("one", "new-layer", "two"))
        for (plan in listOf(listOf("one", "one"), listOf("main"), listOf("--bad"), listOf("bad name")))
            assertFails { validateStackPlan(git, "main", plan) }
        git.git("switch", "one"); Files.writeString(temp.resolve("file.txt"), "changed\n"); git.git("add", ".")
        git.git("-c", "commit.gpgsign=false", "commit", "-m", "one")
        assertFails { validateStackPlan(git, "main", listOf("one", "two")) }
    }
    @Test fun `first layer may fork from older trunk but added layers must contain their parent`() {
        val git = repo()
        Files.writeString(temp.resolve("file.txt"), "advanced main\n"); git.git("add", ".")
        git.git("-c", "commit.gpgsign=false", "commit", "-m", "advance trunk")
        val before = git.head()
        validateStackPlan(git, "main", listOf("one", "two"))
        assertFails { validateStackPlan(git, "main", listOf("one"), allowStaleTrunk = false) }
        assertFails { validateStackPlan(git, "main", listOf("new-layer", "one")) }
        assertEquals(before, git.head()); assertEquals("main", git.branch())
    }
    @Test fun `branch checkout alone does not enable writes and stack checkout verifies registration`() {
        val git = repo()
        git.git("switch", "one")
        val repository = Repository(temp, "acme", "app")
        val commands = mutableListOf<List<String>>()
        val log = mutableListOf<String>()
        var view = CommandResult(2, "", "× current branch one is not part of a stack")
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                             timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
                if (arguments[1] == "api") return CommandResult(1, "", "unavailable")
                commands.add(arguments)
                if (arguments[2] == "view") return view
                if (arguments == listOf("gh", "stack", "checkout", "4")) {
                    view = CommandResult(0, """{"trunk":"main","branches":[{"name":"one"},{"name":"two"}]}""", "")
                    onLine("Fetched stack")
                }
                return CommandResult(0, "", "")
            }
        }
        val loader = StackDetailsLoader(repository, runner, Cancellation())
        val gateway = StackGateway(repository, runner, GitHubGateway(temp, runner))
        assertEquals(StackTracking.MISSING, loader.load(stack).tracking)
        for (action in listOf("sync", "rebase")) {
            assertFails { gateway.operation(action, Cancellation(), log::add, stack) }
        }
        assertFails { StackSubmission(repository, runner).submit(stack, mapOf("one" to true, "two" to true), Cancellation(), log::add) }
        assertTrue(log.isEmpty())
        assertTrue(commands.all { it[2] == "view" })
        gateway.checkoutStack(stack, "one", Cancellation(), log::add)
        assertEquals(listOf("$ gh stack checkout 4", "Fetched stack"), log)
        assertEquals("view", commands.last()[2])
        assertEquals(StackTracking.TRACKED, loader.load(stack).tracking)
        assertEquals(StackTracking.DIFFERENT, gateway.tracking(stack.copy(base = "other")))
        gateway.operation("sync", Cancellation(), log::add, stack)
        assertEquals("$ gh stack sync --remote origin", log.last())
        view = CommandResult(2, "", "unrelated CLI error")
        val failed = loader.load(stack)
        assertEquals(StackTracking.UNKNOWN, failed.tracking)
        assertContains(failed.warning.orEmpty(), "unrelated CLI error")
    }

    @Test fun `wrong local stack refuses writes and scoped rebase checks out selected layer`() {
        val git = repo(); git.git("switch", "two")
        val commands = mutableListOf<List<String>>()
        val runner = fake(stack.copy(base = "wrong"), commands)
        val repository = Repository(temp, "acme", "app")
        assertFails { StackGateway(repository, runner, GitHubGateway(temp, runner)).operation("push", Cancellation(), stack = stack) }
        assertTrue(commands.none { it.getOrNull(2) == "push" })
        val correct = fake(stack, commands)
        assertFails { StackGateway(repository, correct, GitHubGateway(temp, correct)).operation("sync", Cancellation(),
            stack = stack, expectedCheckout = "one") }
        assertTrue(commands.none { it.getOrNull(2) == "sync" })
        StackGateway(repository, correct, GitHubGateway(temp, correct)).operation("sync", Cancellation(),
            stack = stack, expectedCheckout = "two")
        assertEquals(1, commands.count { it == listOf("gh", "stack", "sync", "--remote", "origin") })
        StackGateway(repository, correct, GitHubGateway(temp, correct)).operation("rebase", Cancellation(), stack = stack,
            mode = StackRebaseMode.DOWNSTACK, fromBranch = "one")
        assertEquals("one", git.branch())
        assertTrue(listOf("gh", "stack", "rebase", "--remote", "origin", "--downstack") in commands)
    }
    @Test fun `dirty checkout prevents add and new stack commands`() {
        val git = repo(); Files.writeString(temp.resolve("file.txt"), "uncommitted")
        val commands = mutableListOf<List<String>>(); val runner = fake(commands = commands)
        val gateway = StackGateway(Repository(temp, "acme", "app"), runner, GitHubGateway(temp, runner))
        assertFails { gateway.addLayers(stack, listOf("three", "four"), Cancellation()) }
        assertFails { gateway.create("main", listOf("new"), Cancellation()) }
        assertEquals("main", git.branch()); assertTrue(commands.isEmpty())
    }
    @Test fun `detail loading is read only reports unavailable checks and detects stale parent`() {
        val git = repo(); Files.writeString(temp.resolve("file.txt"), "new base\n"); git.git("add", ".")
        git.git("-c", "commit.gpgsign=false", "commit", "-m", "advance base")
        val before = git.head(); val commands = mutableListOf<List<String>>()
        val details = StackDetailsLoader(Repository(temp, "acme", "app"), fake(commands = commands), Cancellation()).load(stack)
        assertTrue(details.layers.first().needsRebase == true)
        assertFalse(details.needsRepair)
        assertTrue(details.layers.all { it.checks.isEmpty() }); assertNotNull(details.warning)
        assertEquals("main", git.branch()); assertEquals(before, git.head()); assertFalse(git.dirty())
        assertTrue(commands.all { it.take(2) == listOf("gh", "api") && "graphql" in it })
    }
    @Test fun `a conflict already resolved locally needs a push instead of another rebase`() {
        val git = repo()
        fun commit(branch: String, text: String, amend: Boolean = false) {
            git.git("switch", branch); Files.writeString(temp.resolve("$branch.txt"), text); git.git("add", ".")
            git.git(*(listOf("-c", "commit.gpgsign=false", "commit", "-m", text) + if (amend) listOf("--amend") else emptyList()).toTypedArray())
        }
        commit("one", "1"); git.git("switch", "-C", "two", "one"); commit("two", "2")
        var published = git.head()
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                             timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
                if (arguments[1] != "api") return CommandResult(1, "", "unavailable")
                return CommandResult(0, """{"data":{"repository":{
                    "pr1":{"state":"OPEN","baseRefName":"main","mergeable":"MERGEABLE","headRefOid":"$published"},
                    "pr2":{"state":"OPEN","baseRefName":"one","mergeable":"CONFLICTING","headRefOid":"$published"}}}}""", "")
            }
        }
        fun load() = StackDetailsLoader(Repository(temp, "acme", "app"), runner, Cancellation()).load(stack)
        assertEquals("two", load().unresolvedConflict?.layer?.branch, "GitHub already has this commit, so the conflict is real")
        assertFalse(load().conflictsNeedPush)
        // The lower layer moves on: a rebase really is needed.
        commit("one", "1b")
        assertEquals(true, load().layers.last().needsRebase)
        assertFalse(load().conflictsNeedPush)
        git.git("switch", "two"); git.git("-c", "commit.gpgsign=false", "rebase", "one")
        assertTrue(load().conflictsNeedPush); assertNull(load().unresolvedConflict)
        // A lower layer that is behind the base still has to be rebased first.
        commit("main", "trunk")
        assertFalse(load().conflictsNeedPush)
        git.git("reset", "--hard", "HEAD~1")
        assertTrue(load().conflictsNeedPush)
        published = "0123456789012345678901234567890123456789"
        assertFalse(load().conflictsNeedPush, "Someone else pushed a commit this clone doesn't have")
    }
    @Test fun `retargeted PR follows main after squash merge and detects later remote advances`() {
        val git = repo()
        git.git("switch", "one")
        Files.writeString(temp.resolve("file.txt"), "parent")
        git.git("add", ".")
        git.git("-c", "commit.gpgsign=false", "commit", "-m", "parent")
        git.git("switch", "main")
        git.git("merge", "--squash", "one")
        git.git("-c", "commit.gpgsign=false", "commit", "-m", "squashed parent")
        git.git("switch", "-C", "two", "main")
        git.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "child")
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                             timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
                return CommandResult(0, """{"data":{"repository":{
                    "pr1":{"state":"MERGED","baseRefName":"main"},
                    "pr2":{"state":"OPEN","baseRefName":"main"}
                }}}""", "")
            }
        }
        val repo = Repository(temp, "acme", "app")
        val loader = StackDetailsLoader(repo, runner, Cancellation())
        val details = loader.load(stack)
        assertNull(details.layers.first().needsRebase)
        val child = details.layers.last()
        assertEquals("main", child.effectiveBase)
        assertEquals(false, child.needsRebase)
        assertEquals(1, child.counts?.commits)
        assertFalse(details.needsRepair)

        val cached = stack.copy(layers = details.layers.map { it.layer })
        val offline = StackDetailsLoader(repo, fake(), Cancellation())
        assertEquals(false, offline.load(cached).layers.last().needsRebase)
        git.git("switch", "-c", "advanced", "main")
        git.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "new trunk")
        git.git("update-ref", "refs/remotes/origin/main", "HEAD")
        assertEquals(true, loader.load(stack).layers.last().needsRebase)
    }

    @Test fun `PR metadata is fetched in one batch with independent draft and check states`() {
        repo()
        var requests = 0
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
                requests++
                assertTrue(input.orEmpty().contains("baseRefName"))
                assertTrue(input.orEmpty().contains("mergeable mergeStateStatus"))
                assertTrue(input.orEmpty().contains("pr1:pullRequest(number:1)"))
                assertTrue(input.orEmpty().contains("pr2:pullRequest(number:2)"))
                return CommandResult(0, """{"data":{"repository":{
                  "pr1":{"title":"First","state":"OPEN","isDraft":true,"additions":5,"deletions":2,"commits":{"nodes":[{"commit":{"statusCheckRollup":{"state":"FAILURE"}}}]}},
                  "pr2":{"title":"Second","mergeable":"CONFLICTING","mergeStateStatus":"BLOCKED","baseRefName":"main","state":"OPEN","isDraft":false,"additions":8,"deletions":1,"commits":{"nodes":[{"commit":{"statusCheckRollup":{"state":"SUCCESS"}}}]}}
                }}}""", "")
            }
        }
        val details = StackDetailsLoader(Repository(temp, "acme", "app"), runner, Cancellation()).load(stack)
        assertEquals(1, requests); assertNull(details.warning)
        assertEquals("main", details.layers.last().effectiveBase)
        assertTrue(details.layers.last().hasConflicts)
        assertEquals("main", details.layers.last().publishedBase)
        assertEquals(listOf(true, false), details.layers.map { it.draft })
        assertEquals(listOf("FAILURE", "SUCCESS"), details.layers.map { it.checks })
        assertEquals(listOf(5, 8), details.layers.map { it.additions })
        assertEquals(listOf(2, 1), details.layers.map { it.deletions })
    }
    @Test fun `add layer selects the top and create uses the selected base before CLI writes`() {
        val git = repo(); val calls = mutableListOf<List<String>>(); val runner = fake(commands = calls)
        val gateway = StackGateway(Repository(temp, "acme", "app"), runner, GitHubGateway(temp, runner))
        gateway.addLayers(stack, listOf("new-layer"), Cancellation())
        assertEquals("two", git.branch()); assertTrue(listOf("gh", "stack", "add", "new-layer") in calls)
        gateway.create("main", listOf("brand-new"), Cancellation())
        assertEquals("main", git.branch()); assertTrue(listOf("gh", "stack", "init", "--base", "main", "brand-new") in calls)
    }
    /** Tracks the stack like the CLI does; [reply] can replace the outcome of adding a branch. */
    private fun growing(commands: MutableList<List<String>>, layers: MutableList<String> = mutableListOf("one", "two"),
                        reply: (String) -> CommandResult? = { null }) = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
            if (arguments.first() != "gh") return super.run(root, arguments, input, cancellation, timeout, onLine)
            if (arguments.take(3) == listOf("gh", "stack", "view")) return CommandResult(0,
                json.toJson(objectOf("trunk" to "main", "branches" to layers.map { mapOf("name" to it) })), "")
            commands.add(arguments)
            val branch = arguments.last()
            return reply(branch) ?: CommandResult(0, "Added $branch", "").also { layers.add(branch) }
        }
    }
    private fun gateway(runner: ProcessRunner) = StackGateway(Repository(temp, "acme", "app"), runner, GitHubGateway(temp, runner))

    @Test fun `several layers are added one at a time from the bottom up`() {
        repo(); val commands = mutableListOf<List<String>>()
        val result = gateway(growing(commands)).addLayers(stack, listOf("three", "four", "five"), Cancellation())
        assertEquals(listOf("three", "four", "five").map { listOf("gh", "stack", "add", it) }, commands)
        assertEquals(listOf("one", "two", "three", "four", "five"), result.stack.layers.map { it.branch })
        assertNull(result.error); assertTrue(result.remaining.isEmpty())
    }
    @Test fun `a failure part way keeps the added layers and never attempts the rest`() {
        repo(); val commands = mutableListOf<List<String>>()
        val runner = growing(commands) { if (it == "four") CommandResult(1, "", "add refused") else null }
        val result = gateway(runner).addLayers(stack, listOf("three", "four", "five"), Cancellation())
        assertEquals(listOf("three"), result.added); assertEquals(listOf("four", "five"), result.remaining)
        assertEquals(listOf("one", "two", "three"), result.stack.layers.map { it.branch })
        assertTrue(result.error?.message.orEmpty().contains("add refused"))
        assertEquals(listOf("three", "four"), commands.map { it.last() })
    }
    @Test fun `a layer the CLI recorded before failing counts as added`() {
        repo(); val layers = mutableListOf("one", "two")
        val runner = growing(mutableListOf(), layers) { branch -> layers.add(branch); CommandResult(1, "", "late failure") }
        val result = gateway(runner).addLayers(stack, listOf("three", "four"), Cancellation())
        assertEquals(listOf("three"), result.added); assertEquals(listOf("four"), result.remaining)
    }
    @Test fun `cancelling between layers reports what was added`() {
        repo(); val token = Cancellation(); val layers = mutableListOf("one", "two")
        val runner = growing(mutableListOf(), layers) { branch -> layers.add(branch); token.cancel(); CommandResult(0, "Added $branch", "") }
        val result = gateway(runner).addLayers(stack, listOf("three", "four"), token)
        assertEquals(listOf("three"), result.added); assertEquals(listOf("four"), result.remaining)
        assertTrue(result.error is java.util.concurrent.CancellationException)
    }
    @Test fun `nothing is added when the first layer fails or the plan is invalid`() {
        val git = repo(); val commands = mutableListOf<List<String>>()
        val gateway = gateway(growing(commands) { CommandResult(1, "", "add refused") })
        assertFails { gateway.addLayers(stack, listOf("three", "one"), Cancellation()) }
        assertFails { gateway.addLayers(stack, listOf("three", "three"), Cancellation()) }
        assertEquals("main", git.branch()); assertTrue(commands.isEmpty())
        assertFails { gateway.addLayers(stack, listOf("three", "four"), Cancellation()) }
        assertEquals(1, commands.size)
    }
    @Test fun `stack init adopts a layer without checking out the base in a second worktree`() {
        val git = repo()
        val linked = temp.resolveSibling(temp.fileName.toString() + "-composer")
        git.git("worktree", "add", linked.toString(), "two")
        try {
            val calls = mutableListOf<List<String>>()
            val runner = fake(commands = calls)
            val gateway = StackGateway(Repository(linked, "acme", "app"), runner, GitHubGateway(linked, runner))
            val checkout = GitWorkspace(linked, runner)
            checkout.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "unrelated stack")
            val original = git.head()
            gateway.create("main", listOf("one"), Cancellation())
            assertEquals("one", checkout.branch())
            assertEquals(listOf("gh", "stack", "init", "--base", "main", "one"), calls.single())
            checkout.git("switch", "two")
            gateway.create("main", listOf("new-layer", "next"), Cancellation())
            assertEquals("new-layer", checkout.branch())
            assertEquals(original, checkout.head())
            assertEquals(listOf("gh", "stack", "init", "--base", "main", "new-layer", "next"), calls.last())
            assertEquals("main", git.branch())
            assertEquals(original, git.head())
            assertFailsWith<IllegalStateException> {
                gateway.create("one", listOf("main"), Cancellation())
            }
            assertEquals(2, calls.size)
            assertEquals("new-layer", checkout.branch())
        } finally {
            git.git("worktree", "remove", linked.toString())
        }
    }

    @Test fun `rebase recovery is scoped to the stack recorded in the journal`() {
        val git = repo(); val journal = git.commonDir().resolve("gh-stack-rebase-state")
        Files.writeString(journal, """{"originalBranch":"unrelated","stackTrunk":"main"}""")
        assertFalse(stackRebaseInProgress(git, stack))
        val commands = mutableListOf<List<String>>(); val runner = fake(commands = commands)
        val gateway = StackGateway(Repository(temp, "acme", "app"), runner, GitHubGateway(temp, runner))
        assertFails { gateway.operation("abort", Cancellation(), stack = stack) }; assertTrue(commands.isEmpty())
        Files.writeString(journal, """{"originalBranch":"two","stackTrunk":"main"}""")
        assertTrue(stackRebaseInProgress(git, stack))
        val linked = temp.resolveSibling(temp.fileName.toString() + "-linked")
        git.git("worktree", "add", linked.toString(), "one")
        try {
            assertFalse(stackRebaseInProgress(GitWorkspace(linked, runner), stack))
            git.git("switch", "two")
            assertTrue(stackRebaseInProgress(git, stack))
        } finally { git.git("worktree", "remove", linked.toString()) }
        gateway.operation("continue", Cancellation(), stack = stack)
        assertTrue(listOf("gh", "stack", "rebase", "--continue") in commands)
    }
    @Test fun `remote refresh retains newly added unpublished layers`() {
        val pending = stack.copy(layers = stack.layers + StackLayer("three", null))
        val cache = WorkspaceCache(temp)
        assertEquals(pending, cache.mergeStacks(listOf(stack), listOf(pending)).single())
        val published = pending.copy(layers = pending.layers.dropLast(1) + StackLayer("three", 3))
        assertEquals(published, cache.mergeStacks(listOf(published), listOf(pending)).single())
    }

    @Test fun `independent branches prompt for repair until their ancestry is fixed`() {
        val git = repo()
        fun advance(name: String) {
            git.git("switch", name)
            Files.writeString(temp.resolve("$name.txt"), name)
            git.git("add", ".")
            git.git("-c", "commit.gpgsign=false", "commit", "-m", name)
        }
        val loader = StackDetailsLoader(Repository(temp, "acme", "app"), fake(), Cancellation())
        git.git("branch", "three")
        val full = stack.copy(layers = stack.layers + StackLayer("three", 3))
        listOf("one", "two", "three").forEach(::advance)
        val before = git.head()
        val details = loader.load(full)
        assertTrue(details.needsRepair)
        assertEquals(listOf("two", "three"), details.layers.filter { it.repairReason != null }.map { it.layer.branch })
        assertFalse(details.layers.any { it.needsRebase == true })
        assertEquals(before, git.head())
        git.git("switch", "two")
        git.git("-c", "commit.gpgsign=false", "rebase", "one")
        git.git("switch", "three")
        git.git("-c", "commit.gpgsign=false", "rebase", "two")
        assertFalse(loader.load(full).needsRepair)
        Files.writeString(temp.resolve("another.txt"), "change")
        advance("two")
        val behind = loader.load(full)
        assertFalse(behind.needsRepair)
        assertTrue(behind.layers.last().needsRebase == true)
    }

    private fun GitWorkspace.save(name: String, vararg options: String) {
        Files.writeString(temp.resolve("$name.txt"), "$name ${options.size} ${System.nanoTime()}"); git("add", ".")
        git("-c", "commit.gpgsign=false", "commit", "-m", name, *options)
    }
    /** main <- one <- two <- three, all local, with bases recorded by gh-stack. */
    private fun chain(git: GitWorkspace): PrStack {
        var parent = "main"
        val names = listOf("one", "two", "three")
        val bases = names.map { name ->
            git.git("switch", "-C", name, parent)
            git.git("rev-parse", parent).also { git.save(name); parent = name }
        }
        Files.writeString(git.commonDir().resolve("gh-stack"), json.toJson(objectOf("schemaVersion" to 1, "stacks" to listOf(objectOf(
            "trunk" to objectOf("branch" to "main"),
            "branches" to names.zip(bases).map { (name, base) -> objectOf("branch" to name, "base" to base) })))))
        return PrStack(null, "main", names.map { StackLayer(it, null) })
    }

    @Test fun `changing a lower layer asks for a rebase and never for a repair`() {
        val git = repo(); val stack = chain(git)
        val loader = StackDetailsLoader(Repository(temp, "acme", "app"), fake(stack), Cancellation())
        val oldOne = git.git("rev-parse", "one")
        fun check(vararg behind: String) {
            val details = loader.load(stack)
            assertFalse(details.needsRepair, details.layers.mapNotNull { it.repairReason }.toString())
            assertEquals(behind.toList(), details.layers.filter { it.needsRebase == true }.map { it.layer.branch })
        }
        check()
        git.git("switch", "one"); git.save("one", "--amend"); check("two")
        // Rebasing with plain Git fixes the history but leaves gh-stack's recorded bases stale.
        val amended = git.git("rev-parse", "one"); val oldTwo = git.git("rev-parse", "two")
        git.git("-c", "commit.gpgsign=false", "rebase", "--onto", "one", oldOne, "two")
        git.git("-c", "commit.gpgsign=false", "rebase", "--onto", "two", oldTwo, "three")
        assertEquals(setOf("two", "three"), brokenStackBases(git, stack, git.branches().toSet()))
        check()
        assertEquals(amended, StackModification(Repository(temp, "acme", "app"), ProcessRunner()).snapshot(stack).bases["two"])
        git.git("switch", "one"); git.save("one", "--amend"); check("two")
        git.git("switch", "two"); git.save("two", "--amend"); check("two", "three")
    }
}
