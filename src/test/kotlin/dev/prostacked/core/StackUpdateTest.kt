package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.*
import java.time.Duration
import kotlin.test.*

/** GitHub squash-merges the bottom layer, then rebases and force-pushes every layer above it. */
class StackUpdateTest {
    @TempDir lateinit var root: Path
    private val real = ProcessRunner()
    private val git get() = GitWorkspace(root, real)
    private val repo get() = Repository(root, "acme", "app")
    private val backend get() = StackModification(repo, runner)
    private val names = listOf("one", "two", "three", "four")
    private val stack = PrStack(9, "main", names.mapIndexed { i, name -> StackLayer(name, i + 1, "open") })
    private val old = mutableMapOf<String, String>()
    private val published = mutableMapOf<String, String>()
    private val runner = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
            if (arguments.first() != "gh") return real.run(root, arguments, input, cancellation, timeout, onLine)
            val rows = names.mapIndexed { i, name -> """"pr${i + 1}":{"state":"${if (i == 0) "MERGED" else "OPEN"}","baseRefName":"${if (i < 2) "main" else names[i - 1]}","headRefOid":"${published[name] ?: old[name]}"}""" }
            return CommandResult(0, """{"data":{"repository":{${rows.joinToString(",")}}}}""", "")
        }
    }
    private fun g(vararg args: String) = git.git(*args)
    private fun tip(name: String) = g("rev-parse", name)
    private fun edit(line: Int, value: String) {
        val file = root.resolve("file.txt")
        Files.write(file, Files.readAllLines(file).toMutableList().also { it[line] = value }); g("commit", "-am", value)
    }
    private fun line(ref: String, number: Int) = g("show", "$ref:file.txt").lines()[number]
    private fun remote() = git.commonDir().resolve("origin.git")

    /** Two commits per layer. The trunk also gets a teammate's change close to the merged one, which shifts patch context. */
    private fun mergeBottomLayer(fetch: Boolean = true) {
        g("init", "-b", "main"); g("config", "user.name", "Test"); g("config", "user.email", "test@example.invalid"); g("config", "commit.gpgsign", "false")
        Files.write(root.resolve("file.txt"), List(30) { "line$it" }); g("add", "."); g("commit", "-m", "base")
        var parent = "main"
        val bases = names.mapIndexed { i, name ->
            tip(parent).also { g("switch", "-c", name, parent); edit(i * 6, "$name-a"); edit(i * 6 + 1, "$name-b"); old[name] = git.head(); parent = name }
        }
        Files.writeString(git.commonDir().resolve("gh-stack"), json.toJson(objectOf("schemaVersion" to 1, "stacks" to listOf(objectOf("number" to 9,
            "trunk" to objectOf("branch" to "main"), "branches" to names.zip(bases).map { (name, base) -> objectOf("branch" to name, "base" to base) })))))
        g("clone", "--bare", root.toString(), remote().toString()); g("remote", "add", "origin", remote().toString()); g("fetch", "origin")
        g("switch", "--detach", "main"); edit(9, "teammate"); g("merge", "--squash", "one"); g("commit", "-m", "one (#1)")
        var up = git.head(); publish("main", up)
        names.drop(1).forEachIndexed { i, name -> g("switch", "--detach", old.getValue(name)); g("rebase", "--onto", up, old.getValue(names[i])); up = git.head(); publish(name, up) }
        g("switch", "four")
        if (fetch) g("fetch", "origin")
    }
    private fun publish(name: String, sha: String) { g("push", "--force", remote().toString(), "$sha:refs/heads/$name"); published[name] = sha }
    private fun details() = StackDetailsLoader(repo, runner, Cancellation()).load(stack)
    private fun preview() = backend.previewRestore(stack.copy(layers = details().layers.map { it.layer }), Cancellation())
    private fun update(): Map<String, String> {
        val plan = preview()
        assertTrue(plan.allowed, plan.layers.joinToString { "${it.name}: ${it.status}" })
        return backend.restoreRemote(plan, Cancellation()).also {
            names.drop(1).forEach { name -> assertEquals(plan.layers.single { it.name == name }.local, tip("${plan.backup}/$name"), "Every old tip is backed up") }
            (listOf("origin/main") + names.drop(1)).zipWithNext().forEach { (lower, upper) -> assertTrue(git.ancestor(lower, upper), "$upper builds on $lower") }
            assertEquals(old["one"], tip("one"), "The merged layer is untouched")
            assertFalse(git.dirty())
        }
    }

    @Test fun `layers GitHub rebased are recognized and updated without rewriting anything`() {
        mergeBottomLayer(fetch = false)
        val before = details()
        assertEquals(names.drop(1), before.newerOnGitHub.map { it.layer.branch }, "Known even before the new commits are fetched")
        assertFalse(before.needsRepair); assertTrue(before.layers.none { it.needsRebase == true })
        assertTrue(update().isEmpty(), "Nothing to push")
        names.drop(1).forEach { assertEquals(published[it], tip(it)) }
        assertEquals("four", git.branch())
        val after = details()
        assertTrue(after.newerOnGitHub.isEmpty()); assertFalse(after.needsRepair)
        assertEquals(listOf(null, false, false, false), after.layers.map { it.needsRebase })
        assertFalse(preview().changed)
    }

    @Test fun `unpushed commits are kept on top and the layers above follow`() {
        mergeBottomLayer()
        g("switch", "two"); edit(28, "mine")
        assertEquals(listOf("two"), PublishedHistory(git, "origin", "main").unpushed(names))
        assertEquals(names.drop(1), details().newerOnGitHub.map { it.layer.branch })
        val changed = update()
        assertEquals(setOf("two", "three", "four"), changed.keys)
        assertEquals(published["two"], tip("two^"), "GitHub's commits keep their identity")
        names.drop(1).forEach { assertEquals("mine", line(it, 28)); assertEquals("teammate", line(it, 9)) }
        assertEquals("four-b", line("four", 19))
        assertEquals("7", g("rev-list", "--count", "origin/main..four"))
        assertTrue(details().newerOnGitHub.isEmpty(), "Local work now waits for a push")
    }

    @Test fun `an unpushed commit on the top layer leaves the others alone`() {
        mergeBottomLayer(); edit(28, "mine")
        assertEquals(setOf("four"), update().keys)
        assertEquals(published["three"], tip("three")); assertEquals(published["four"], tip("four^"))
    }

    @Test fun `replaying one layer by hand no longer blocks the rest`() {
        mergeBottomLayer()
        g("rebase", "--onto", "origin/main", old.getValue("one"), "two")
        assertTrue(update().isEmpty())
        assertEquals(published["two"], tip("two"))
    }

    @Test fun `layers above a layer replayed and pushed by hand are replayed onto it`() {
        mergeBottomLayer()
        g("rebase", "--onto", "origin/main", old.getValue("one"), "two"); g("commit", "--amend", "-m", "reworded")
        g("push", "--force", "origin", "two"); published["two"] = tip("two")
        val hand = tip("two")
        assertEquals(setOf("three", "four"), update().keys)
        assertEquals(hand, tip("two")); assertEquals("4", g("rev-list", "--count", "two..four"))
        // The same applies once every local copy matches GitHub.
        g("push", "--force", "origin", "three", "four"); published["three"] = tip("three"); published["four"] = tip("four")
        g("switch", "two"); g("commit", "--amend", "-m", "again"); g("push", "--force", "origin", "two"); published["two"] = tip("two")
        assertEquals(setOf("three", "four"), update().keys)
    }

    @Test fun `a branch rewritten here is never mistaken for one GitHub rewrote`() {
        mergeBottomLayer(); update()
        g("switch", "four"); g("commit", "--amend", "-m", "amended here")
        assertTrue(details().newerOnGitHub.isEmpty())
        edit(28, "and more")
        assertTrue(details().newerOnGitHub.isEmpty())
        val mine = tip("four")
        // GitHub rewrites the branch again. The amended commit exists in both, so neither copy may win silently.
        g("switch", "--detach", published.getValue("four")); g("commit", "--amend", "-m", "theirs"); publish("four", git.head()); g("switch", "four"); g("fetch", "origin")
        val plan = preview()
        assertFalse(plan.allowed); assertContains(plan.layers.last().status, "local-only")
        assertEquals(mine, tip("four"))
    }

    @Test fun `a conflicting unpushed commit stops the update and changes nothing`() {
        mergeBottomLayer()
        g("switch", "two"); edit(9, "conflicts with teammate")
        val tips = names.associateWith(::tip)
        val plan = preview()
        assertContains(assertFails { backend.restoreRemote(plan, Cancellation()) }.message.orEmpty(), "Original branches are unchanged")
        assertEquals(tips, names.associateWith(::tip)); assertEquals("two", git.branch()); assertFalse(git.dirty())
    }

    @Test fun `being behind a newer trunk does not block the update`() {
        mergeBottomLayer()
        g("switch", "--detach", "origin/main"); edit(29, "later"); publish("main", git.head()); g("switch", "four")
        val plan = preview()
        assertTrue(plan.allowed); assertTrue(backend.restoreRemote(plan, Cancellation()).isEmpty())
        names.drop(1).forEach { assertEquals(published[it], tip(it)) }
        assertTrue(details().layers[1].needsRebase == true)
    }

    @Test fun `checking out a rewritten branch explains itself and can replace a copy with nothing unpushed`() {
        mergeBottomLayer(fetch = false)
        fun pull(name: String) = PullRequest(2, "", "", "me", name, "main", published.getValue(name), "", "open", false, "", "", "acme/app")
        val change = assertFailsWith<RewrittenBranchException> { git.checkout(pull("two"), repo, Cancellation()) }
        assertFalse(change.unpushed); assertEquals(old["two"], tip("two"))
        val backup = git.replaceWithPublished(change, "origin")
        assertEquals(old["two"], tip(backup)); assertEquals(published["two"], tip("two")); assertEquals("four", git.branch())
        edit(28, "mine")
        val risky = assertFailsWith<RewrittenBranchException> { git.checkout(pull("four"), repo, Cancellation()) }
        assertTrue(risky.unpushed); assertFails { git.replaceWithPublished(risky, "origin") }
        assertEquals("mine", line("four", 28))
    }
}
