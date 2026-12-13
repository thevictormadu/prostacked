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
            descendants(panel).filterIsInstance<javax.swing.JButton>().single { it.text == "↑" }.doClick()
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

}
