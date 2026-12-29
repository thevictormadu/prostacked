package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class StackModificationTest {
    @TempDir lateinit var root: Path
    private val runner = ProcessRunner()
    private val repo get() = Repository(root, "test", "repo")
    private val git get() = GitWorkspace(root, runner)
    private fun commit(file: String, body: String) {
        Files.writeString(root.resolve(file), body); git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", file)
    }
    private fun setup(conflict: Boolean = false): PrStack {
        git.git("init", "-b", "main"); git.git("config", "user.name", "Test"); git.git("config", "user.email", "test@example.invalid")
        git.git("config", "commit.gpgsign", "false")
        commit("base", "base\n")
        val base = git.head()
        git.git("switch", "-c", "one"); commit("one", "first\n")
        val one = git.head()
        git.git("switch", "-c", "two"); commit(if (conflict) "one" else "two", "second\n")
        val stack = PrStack(4, "main", listOf(StackLayer("one", 1, "open"), StackLayer("two", 2, "open")))
        Files.writeString(git.commonDir().resolve("gh-stack"), json.toJson(objectOf("schemaVersion" to 1, "repository" to "test/repo", "stacks" to listOf(
            objectOf("number" to 4, "trunk" to objectOf("branch" to "main", "head" to base), "branches" to listOf(
                objectOf("branch" to "one", "base" to base, "pullRequest" to objectOf("number" to 1)),
                objectOf("branch" to "two", "base" to one, "pullRequest" to objectOf("number" to 2))))))))
        return stack
    }
    @Test fun `fold above keeps the destination PR original commits source branches and recovery refs`() {
        val stack = setup()
        val backend = StackModification(repo, runner)
        val snapshot = backend.snapshot(stack)
        val plan = requireNotNull(StackFold.ABOVE.plan(stack, "one"))
        assertEquals(plan, StackFold.DOWN.plan(stack, "two"))
        val preview = backend.preview(snapshot, plan.edits, Cancellation())
        assertEquals(StackLayerCounts(2, 2), preview.counts["one"])
        assertEquals(snapshot.heads["one"], git.git("rev-parse", "one"))
        val updated = backend.apply(snapshot, plan.edits, Cancellation()) {}
        assertTrue(updated.locallyModified)
        assertEquals(stack.layers.first(), updated.layers.single())
        assertEquals("one", git.branch())
        assertEquals(snapshot.heads["two"], git.head())
        assertEquals(snapshot.heads["two"], git.git("rev-parse", "two"))
        assertEquals(snapshot.heads["main"], git.git("rev-parse", "main"))
        assertEquals(snapshot.heads["one"], git.git("for-each-ref", "--format=%(objectname)", "refs/prostacked/modify/*/one").trim())
        assertEquals(snapshot.heads["main"], backend.snapshot(updated).bases["one"])
        assertFalse(backend.interrupted())
    }

    @Test fun `fold plans respect stack bounds and preserve bottom to top commit order`() {
        val stack = PrStack(9, "main", listOf("a", "b", "c", "d").map { StackLayer(it, null) })
        assertNull(StackFold.DOWN.plan(stack, "a"))
        assertNull(StackFold.ABOVE.plan(stack, "d"))
        assertNull(StackFold.DOWN.plan(stack, "main"))
        assertNull(StackFold.ABOVE.plan(stack, null))
        val down = requireNotNull(StackFold.DOWN.plan(stack, "c"))
        assertEquals(listOf("a", "b", "d"), down.edits.map { it.branch })
        assertEquals(listOf("b", "c"), down.edits[1].sources)
        val above = requireNotNull(StackFold.ABOVE.plan(stack, "b"))
        assertEquals(listOf("a", "b"), above.edits.map { it.branch })
        assertEquals(listOf("b", "c", "d"), above.edits[1].sources)
        assertNull(StackFold.ABOVE.plan(stack.copy(layers = stack.layers + StackLayer("e", 5, "merged")), "b"))
    }

    @Test fun `native reorder previews per-layer changes and updates refs and catalog together`() {
        val stack = setup(); val backend = StackModification(repo, runner); val before = backend.snapshot(stack)
        val plan = listOf(StackEditLayer("two", listOf("two")), StackEditLayer("one", listOf("one")))
        val preview = backend.preview(before, plan, Cancellation())
        assertEquals(mapOf("two" to StackLayerCounts(1, 1), "one" to StackLayerCounts(1, 1)), preview.counts)
        assertEquals(before.heads.getValue("two"), git.head())
        val updated = backend.apply(before, plan, Cancellation()) {}
        assertEquals(listOf("two", "one"), updated.layers.map { it.branch })
        assertEquals("two", git.branch())
        assertEquals(0, runner.run(root, listOf("git", "merge-base", "--is-ancestor", "two", "one")).code)
        assertFalse(Files.exists(root.resolve("one"))); assertTrue(Files.exists(root.resolve("two")))
        assertEquals(listOf("two", "one"), backend.snapshot(updated).stack.layers.map { it.branch })
        assertFalse(backend.interrupted())
    }
    @Test fun `fold insert and rename preserve commits and dropped branch`() {
        val stack = setup(); val backend = StackModification(repo, runner); val before = backend.snapshot(stack)
        val plan = listOf(StackEditLayer("combined", listOf("one", "two")), StackEditLayer("new", emptyList()))
        assertEquals(mapOf("combined" to StackLayerCounts(2, 2), "new" to StackLayerCounts(0, 0)), backend.preview(before, plan, Cancellation()).counts)
        backend.apply(before, plan, Cancellation()) {}
        assertEquals("combined", git.branch())
        assertEquals(before.heads.getValue("one"), git.git("rev-parse", "one"))
        assertEquals(2, git.git("rev-list", "--count", "main..combined").toInt())
    }
    @Test fun `conflicting reorder leaves checkout refs and catalog untouched and removes preview worktree`() {
        val stack = setup(true); val backend = StackModification(repo, runner); val before = backend.snapshot(stack)
        assertFailsWith<IllegalStateException> { backend.apply(before, listOf(StackEditLayer("two", listOf("two")), StackEditLayer("one", listOf("one"))), Cancellation()) {} }
        assertEquals(before.heads.getValue("two"), git.head()); assertEquals("two", git.branch())
        assertEquals(before.catalog, Files.readString(git.commonDir().resolve("gh-stack")))
        assertEquals(1, git.git("worktree", "list", "--porcelain").lines().count { it.startsWith("worktree ") })
        assertFalse(backend.interrupted())
    }
    @Test fun `stale dialog and cancelled edit do not modify original branches`() {
        val stack = setup(); val backend = StackModification(repo, runner); val before = backend.snapshot(stack)
        val plan = listOf(StackEditLayer("one", listOf("one")), StackEditLayer("renamed", listOf("two")))
        val cancelled = Cancellation().apply { cancel() }
        assertFails { backend.apply(before, plan, cancelled) {} }
        commit("extra", "extra")
        assertFailsWith<IllegalStateException> { backend.apply(before, plan, Cancellation()) {} }
        assertFalse("renamed" in git.branches())
    }
    @Test fun `failed checkout after refs commit rolls back including newly created branches`() {
        val stack = setup()
        var failed = false
        val failCheckout = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (!failed && arguments == listOf("git", "switch", "--", "renamed")) { failed = true; return CommandResult(1, "", "test failure") }
                return super.run(root, arguments, input, cancellation, timeout, onLine)
            }
        }
        val backend = StackModification(repo, failCheckout); val before = backend.snapshot(stack)
        assertFails { backend.apply(before, listOf(StackEditLayer("one", listOf("one")), StackEditLayer("renamed", listOf("two"))), Cancellation()) {} }
        assertTrue(failed); assertEquals("two", git.branch()); assertEquals(before.heads.getValue("two"), git.head())
        assertFalse("renamed" in git.branches()); assertEquals(before.catalog, Files.readString(git.commonDir().resolve("gh-stack")))
        assertFalse(backend.interrupted())
    }
    @Test fun `interrupted rollback can be restored on the next run`() {
        val stack = setup()
        var failures = 0
        val failCheckout = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (failures < 2 && arguments.take(3) == listOf("git", "switch", "--")) { failures++; return CommandResult(1, "", "simulated interrupted checkout") }
                return super.run(root, arguments, input, cancellation, timeout, onLine)
            }
        }
        val backend = StackModification(repo, failCheckout); val before = backend.snapshot(stack)
        assertFails { backend.apply(before, listOf(StackEditLayer("one", listOf("one")), StackEditLayer("renamed", listOf("two"))), Cancellation()) {} }
        assertTrue(backend.interrupted())
        StackModification(repo, runner).restoreInterrupted()
        assertEquals("two", git.branch()); assertEquals(before.heads.getValue("two"), git.head())
        assertFalse("renamed" in git.branches()); assertFalse(backend.interrupted())
    }
    @Test fun `native dialog rearranges layers and renders updated counts`() {
        val stack = setup(); val backend = StackModification(repo, runner); val before = backend.snapshot(stack)
        val ready = java.util.concurrent.CountDownLatch(1)
        lateinit var panel: dev.prostacked.ui.StackModifyPanel
        fun descendants(c: java.awt.Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is java.awt.Container) descendants(it) else emptyList() }
        javax.swing.SwingUtilities.invokeAndWait {
            panel = dev.prostacked.ui.StackModifyPanel(before, backend) { if (it) ready.countDown() }
            // DialogWrapper queries minimum size before the wrapped paragraphs are laid out.
            val dialogContent = dev.prostacked.ui.standardDialogPanel(panel)
            assertTrue(dialogContent.minimumSize.height <= dialogContent.preferredSize.height)
            assertTrue(dialogContent.preferredSize.height <= com.intellij.util.ui.JBUI.scale(480))
            val list = descendants(panel).filterIsInstance<javax.swing.JList<*>>().single()
            list.setSelectedValue("one", false)
            descendants(panel).filterIsInstance<javax.swing.JButton>().single { it.accessibleContext.accessibleName == "Move up" }.doClick()
        }
        try {
            assertTrue(ready.await(20, java.util.concurrent.TimeUnit.SECONDS), "Native preview did not finish")
            javax.swing.SwingUtilities.invokeAndWait {
                assertEquals(listOf("two", "one"), panel.plan.map { it.branch })
                panel.addNotify()
                panel.setSize(panel.preferredSize)
                fun layout(c: java.awt.Container) { c.doLayout(); c.components.filterIsInstance<java.awt.Container>().forEach(::layout) }
                repeat(3) { layout(panel) }
                val image = java.awt.image.BufferedImage(panel.width, panel.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
                image.createGraphics().let { panel.paint(it); it.dispose() }
                val path = Path.of("build/reports/ui/modify-stack.png"); Files.createDirectories(path.parent)
                javax.imageio.ImageIO.write(image, "png", path.toFile())
                panel.removeNotify()
            }
        } finally { javax.swing.SwingUtilities.invokeAndWait { panel.close() } }
    }


    private fun divergedStack(): PrStack {
        val stack = setup()
        val remote = git.commonDir().resolve("test-origin.git")
        git.git("clone", "--bare", ".", remote.toString())
        git.git("remote", "add", "origin", remote.toString())
        git.git("switch", "-C", "two", "main")
        commit("two", "second\n")
        return stack
    }

    @Test fun `restore independent patches with backups and repair recorded layer bases without pushing`() {
        val stack = divergedStack()
        val original = git.head()
        val backend = StackModification(repo, runner)
        assertEquals("two", brokenStackBases(git, stack, git.branches().toSet()).singleOrNull())
        val catalog = git.commonDir().resolve("gh-stack")
        Files.writeString(catalog, Files.readString(catalog).replace(git.git("rev-parse", "one"), original))
        val plan = backend.previewRestore(stack, Cancellation())
        assertEquals(original, git.head())
        assertTrue(plan.allowed, plan.toString())
        assertTrue(plan.layers.last().metadataChanged)
        val remoteBefore = git.git("ls-remote", "origin")
        backend.restoreRemote(plan, Cancellation())
        assertEquals("two", git.branch())
        assertEquals(original, git.git("rev-parse", "${plan.backup}/two"))
        assertEquals(git.git("rev-parse", "origin/two"), git.head())
        assertEquals("first\n", Files.readString(root.resolve("one")))
        assertTrue(brokenStackBases(git, stack, git.branches().toSet()).isEmpty())
        assertEquals(remoteBefore, git.git("ls-remote", "origin"))
        assertFalse(backend.previewRestore(stack, Cancellation()).allowed)
        assertFalse(backend.interrupted())
    }

    @Test fun `unpublished work and stale previews prevent restore`() {
        val stack = divergedStack()
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(stack, Cancellation())
        commit("local", "keep me")
        val local = git.head()
        assertFails { backend.restoreRemote(plan, Cancellation()) }
        val blocked = backend.previewRestore(stack, Cancellation())
        assertFalse(blocked.allowed)
        assertContains(blocked.layers.last().status, "local-only")
        assertFails { backend.restoreRemote(blocked, Cancellation()) }
        assertEquals(local, git.head())
        assertEquals("keep me", Files.readString(root.resolve("local")))
        assertFalse(backend.interrupted())
    }

    @Test fun `worktree ownership and dirty files block stack restore`() {
        val stack = divergedStack()
        val backend = StackModification(repo, runner)
        val linked = git.commonDir().resolve("linked")
        git.git("worktree", "add", linked.toString(), "one")
        val blocked = backend.previewRestore(stack, Cancellation())
        assertFalse(blocked.allowed)
        assertContains(blocked.layers.first().status, "another worktree")
        Files.writeString(root.resolve("two"), "edited")
        assertFails { backend.previewRestore(stack, Cancellation()) }
    }

    @Test fun `restore keeps merged prefix untouched even after its remote branch was deleted`() {
        val stack = divergedStack()
        val active = stack.copy(layers = listOf(stack.layers.first().copy(state = "merged"), stack.layers.last()))
        val one = git.git("rev-parse", "one")
        git.git("--git-dir=.git/test-origin.git", "update-ref", "refs/heads/main", one)
        git.git("--git-dir=.git/test-origin.git", "update-ref", "-d", "refs/heads/one")
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(active, Cancellation())
        assertEquals(listOf("two"), plan.layers.map { it.name })
        backend.restoreRemote(plan, Cancellation())
        assertEquals(one, git.git("rev-parse", "one"))
        assertEquals(git.git("rev-parse", "origin/two"), git.head())
    }

    @Test fun `remote changes after preview require a new confirmation`() {
        val stack = divergedStack()
        val old = git.head()
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(stack, Cancellation())
        git.git("--git-dir=.git/test-origin.git", "update-ref", "refs/heads/two", git.git("rev-parse", "main"))
        assertFails { backend.restoreRemote(plan, Cancellation()) }
        assertEquals(old, git.head())
        assertFalse(backend.previewRestore(stack, Cancellation()).allowed)
        git.git("--git-dir=.git/test-origin.git", "update-ref", "-d", "refs/heads/two")
        assertFails { backend.previewRestore(stack, Cancellation()) }
    }

    @Test fun `independent layer with shifted diff context must replay to exact remote tree`() {
        val stack = setup()
        git.git("switch", "main")
        commit("config", "A=1\nB=1\nC=1\nD=1\n")
        git.git("switch", "-C", "one", "main")
        commit("config", "A=2\nB=1\nC=1\nD=1\n")
        git.git("switch", "-C", "two", "one")
        commit("config", "A=2\nB=1\nC=2\nD=1\n")
        val remote = git.commonDir().resolve("test-origin.git")
        git.git("clone", "--bare", ".", remote.toString())
        git.git("remote", "add", "origin", remote.toString())
        git.git("switch", "-C", "two", "main")
        commit("config", "A=1\nB=1\nC=2\nD=1\n")
        git.git("fetch", "origin")
        assertEquals("1", git.git("rev-list", "--count", "--left-only", "--cherry-pick", "two...refs/remotes/origin/two"))
        val backend = StackModification(repo, runner)
        assertTrue(backend.previewRestore(stack, Cancellation()).allowed)
        assertEquals("A=1\nB=1\nC=2\nD=1\n", Files.readString(root.resolve("config")))
    }

    @Test fun `restore from main or an unrelated branch never switches the current checkout`() {
        val stack = divergedStack()
        val original = git.head()
        git.git("switch", "main")
        val noSwitch = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                check(arguments.getOrNull(1) !in setOf("switch", "checkout", "reset")) { "Unexpected checkout change" }
                return super.run(root, arguments, input, cancellation, timeout, onLine)
            }
        }
        val backend = StackModification(repo, noSwitch)
        for (name in listOf("main", "unrelated")) {
            if (name != "main") {
                git.git("switch", "-c", name)
                commit("other", "unrelated work")
                git.git("update-ref", "refs/heads/two", original)
            }
            val head = git.head()
            val plan = backend.previewRestore(stack, Cancellation())
            assertEquals(name, plan.checkout)
            assertTrue(plan.allowed)
            backend.restoreRemote(plan, Cancellation())
            assertEquals(name, git.branch())
            assertEquals(head, git.head())
            assertFalse(git.dirty())
            assertEquals(original, git.git("rev-parse", "${plan.backup}/two"))
            assertEquals(git.git("rev-parse", "origin/two"), git.git("rev-parse", "two"))
            assertFalse(backend.interrupted())
        }
    }

    @Test fun `restore from the base still rejects checkout changes and detached HEAD`() {
        val stack = divergedStack()
        val backend = StackModification(repo, runner)
        val original = git.head()
        git.git("switch", "main")
        val plan = backend.previewRestore(stack, Cancellation())
        git.git("switch", "-c", "other")
        assertFails { backend.restoreRemote(plan, Cancellation()) }
        git.git("switch", "--detach")
        assertContains(assertFails { backend.previewRestore(stack, Cancellation()) }.message.orEmpty(), "detached")
        assertEquals(original, git.git("rev-parse", "two"))
    }

    private fun independent(): PrStack {
        val stack = divergedStack()
        git.git("push", "--force", "origin", "two")
        return stack
    }

    @Test fun `repair rebuilds independent published layers locally then pushes only on request`() {
        val stack = independent()
        val original = git.head()
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(stack, Cancellation())
        assertTrue(plan.allowed)
        assertEquals(setOf("two"), plan.replay!!.changes.keys)
        val changed = backend.restoreRemote(plan, Cancellation())
        assertEquals(setOf("two"), changed.keys)
        assertEquals(original, git.git("rev-parse", "${plan.backup}/two"))
        assertEquals(original, git.git("rev-parse", "origin/two"))
        assertEquals(git.git("rev-parse", "one"), git.git("rev-parse", "two^"))
        assertEquals("two", git.git("diff", "--name-only", "one", "two", "--"))
        assertTrue(brokenStackBases(git, stack, git.branches().toSet()).isEmpty())
        backend.pushRepair(plan, changed, Cancellation())
        assertFalse(backend.previewRestore(stack, Cancellation()).changed)
    }

    /** one is published; two and three exist only locally, with three started from main by mistake. */
    private fun unpublished(): PrStack {
        val stack = setup()
        val remote = git.commonDir().resolve("test-origin.git")
        git.git("init", "--bare", remote.toString()); git.git("remote", "add", "origin", remote.toString())
        git.git("push", "origin", "main", "one")
        git.git("switch", "-c", "three", "main"); commit("three", "third\n")
        val catalog = git.commonDir().resolve("gh-stack")
        val parsed = com.google.gson.JsonParser.parseString(Files.readString(catalog)).asJsonObject
        parsed.items("stacks").single().getAsJsonArray("branches").add(objectOf("branch" to "three", "base" to git.git("rev-parse", "two")))
        Files.writeString(catalog, json.toJson(parsed))
        return stack.copy(layers = listOf(stack.layers.first(), StackLayer("two", null), StackLayer("three", null)))
    }

    @Test fun `repair handles layers that were never pushed and does not publish them`() {
        val stack = unpublished(); val original = git.head()
        val backend = StackModification(repo, runner)
        val remoteBefore = git.git("ls-remote", "origin")
        val plan = backend.previewRestore(stack, Cancellation())
        assertTrue(plan.allowed, plan.toString())
        assertEquals(listOf(true, false, false), plan.layers.map { it.published })
        assertEquals(setOf("three"), plan.replay!!.changes.keys)
        assertTrue(backend.restoreRemote(plan, Cancellation()).isEmpty(), "Local-only layers are not offered for a force push")
        assertEquals(git.git("rev-parse", "two"), git.git("rev-parse", "three^"))
        assertEquals(original, git.git("rev-parse", "${plan.backup}/three"))
        assertEquals(remoteBefore, git.git("ls-remote", "origin"))
        assertFalse(backend.previewRestore(stack, Cancellation()).changed)
    }

    @Test fun `repair pushes rewritten published layers without their local-only descendants`() {
        val stack = unpublished()
        git.git("switch", "main"); commit("trunk", "new trunk"); git.git("push", "origin", "main")
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(stack, Cancellation())
        val changed = backend.restoreRemote(plan, Cancellation())
        assertEquals(setOf("one"), changed.keys)
        backend.pushRepair(plan, changed, Cancellation())
        val heads = git.git("ls-remote", "--heads", "origin").lines().map { it.substringAfter("refs/heads/") }
        assertEquals(setOf("main", "one"), heads.toSet())
        assertEquals(git.git("rev-parse", "one"), git.git("rev-parse", "origin/one"))
    }

    @Test fun `a published layer missing from the remote still stops the repair`() {
        val stack = unpublished().let { it.copy(layers = it.layers.map { layer -> if (layer.branch == "two") layer.copy(pr = 2) else layer }) }
        assertContains(assertFails { StackModification(repo, runner).previewRestore(stack, Cancellation()) }.message.orEmpty(), "Fetch stack branches")
    }

    @Test fun `repair refuses a push after a remote update`() {
        val stack = independent()
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(stack, Cancellation())
        val changed = backend.restoreRemote(plan, Cancellation())
        git.git("--git-dir=.git/test-origin.git", "update-ref", "refs/heads/two", git.git("rev-parse", "main"))
        assertFails { backend.pushRepair(plan, changed, Cancellation()) }
    }

    @Test fun `existing branches can be stacked before init and add without writing a catalog`() {
        independent()
        Files.delete(git.commonDir().resolve("gh-stack"))
        val backend = StackModification(repo, runner)
        val names = listOf("one", "two")
        val replay = git.composerReplay("main", names, Cancellation())!!
        backend.prepareBranches("main", names, replay, Cancellation())
        assertNull(git.composerReplay("main", names, Cancellation()))
        git.git("switch", "-c", "three", "main")
        commit("three", "third")
        val add = git.composerReplay("two", listOf("three"), Cancellation())!!
        backend.prepareBranches("two", listOf("three"), add, Cancellation())
        assertTrue(git.ancestor("two", "three"))
        assertFalse(Files.exists(git.commonDir().resolve("gh-stack")))
    }

    @Test fun `conflicting repair leaves refs and tracking untouched`() {
        val stack = independent()
        commit("one", "conflicting")
        git.git("push", "origin", "two")
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(stack, Cancellation())
        val old = git.head()
        assertFails { backend.restoreRemote(plan, Cancellation()) }
        assertEquals(old, git.head())
        assertEquals(plan.catalog, Files.readString(git.commonDir().resolve("gh-stack")))
        assertFalse(git.dirty())
    }

    @Test fun `repair keeps a squash merged layer out of active replay`() {
        val stack = setup()
        val original = git.git("rev-parse", "one")
        git.git("switch", "main")
        commit("one", "first\n")
        // A distinct trunk commit makes the new parent unambiguous.
        commit("trunk", "new")
        val remote = git.commonDir().resolve("test-origin.git")
        git.git("clone", "--bare", ".", remote.toString())
        git.git("remote", "add", "origin", remote.toString())
        val active = stack.copy(layers = listOf(stack.layers.first().copy(state = "merged"), stack.layers.last()))
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(active, Cancellation())
        assertEquals(setOf("two"), plan.replay!!.changes.keys)
        backend.restoreRemote(plan, Cancellation())
        assertEquals(original, git.git("rev-parse", "one"))
        assertEquals("main", git.branch())
        assertEquals(git.head(), git.git("rev-parse", "two^"))
    }

    @Test fun `partial overlap is not an independent branch`() {
        setup()
        git.git("switch", "one")
        commit("extra", "extra")
        assertFailsWith<IllegalStateException> { git.composerReplay("main", listOf("one", "two"), Cancellation()) }
    }

    @Test fun `metadata only repair keeps original commit identities`() {
        val stack = setup()
        val remote = git.commonDir().resolve("test-origin.git")
        git.git("clone", "--bare", ".", remote.toString())
        git.git("remote", "add", "origin", remote.toString())
        val catalog = git.commonDir().resolve("gh-stack")
        Files.writeString(catalog, Files.readString(catalog).replace(git.git("rev-parse", "one"), git.head()))
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(stack, Cancellation())
        assertTrue(plan.allowed)
        assertNull(plan.replay)
        assertTrue(backend.restoreRemote(plan, Cancellation()).isEmpty())
        assertFalse(backend.previewRestore(stack, Cancellation()).changed)
    }

    @Test fun `four independent branches form one chain with multi commit layers and a newer remote trunk`() {
        val stack = independent()
        val catalog = git.commonDir().resolve("gh-stack")
        val parsed = com.google.gson.JsonParser.parseString(Files.readString(catalog)).asJsonObject
        val branches = parsed.items("stacks").single().getAsJsonArray("branches")
        val more = listOf(StackLayer("three", 3), StackLayer("four", 4))
        for (layer in more) {
            git.git("switch", "-c", layer.branch, "main")
            commit(layer.branch, "initial")
            commit(layer.branch, "final")
            git.git("push", "origin", layer.branch)
            branches.add(objectOf("branch" to layer.branch, "base" to git.git("rev-parse", "main")))
        }
        Files.writeString(catalog, json.toJson(parsed))
        git.git("switch", "main")
        commit("trunk", "update")
        git.git("push", "origin", "main")
        val full = stack.copy(layers = stack.layers + more)
        val backend = StackModification(repo, runner)
        val plan = backend.previewRestore(full, Cancellation())
        val changed = backend.restoreRemote(plan, Cancellation())
        assertEquals(4, changed.size)
        assertEquals("main", git.branch())
        var parent = "main"
        for (layer in full.layers) {
            assertTrue(git.ancestor(parent, layer.branch))
            assertEquals(layer.branch, git.git("diff", "--name-only", parent, layer.branch, "--"))
            assertEquals(if (layer in more) "2" else "1", git.git("rev-list", "--count", "$parent..${layer.branch}"))
            parent = layer.branch
        }
        backend.pushRepair(plan, changed, Cancellation())
        assertFalse(backend.previewRestore(full, Cancellation()).changed)
    }
}
