package dev.prostacked.ui

import com.intellij.execution.ui.ConsoleView
import dev.prostacked.core.ProcessRunner
import dev.prostacked.core.StackSubmissionResult
import dev.prostacked.core.StackRemovalResult
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.lang.reflect.Proxy
import kotlin.test.*

class StackOperationTerminalTest {
    @TempDir lateinit var root: Path

    private fun recordingConsole(output: StringBuilder): ConsoleView {
        val console = Proxy.newProxyInstance(ConsoleView::class.java.classLoader, arrayOf(ConsoleView::class.java)) { _, method, args ->
            when (method.name) {
                "clear" -> output.clear()
                "print" -> output.append(args[0] as String)
                else -> error("Unexpected console call: ${method.name}")
            }
            null
        } as ConsoleView

        return console
    }

    @Test fun `rebase preserves repeated stdout and stderr without replaying the captured result`() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")))
        val output = StringBuilder()
        val terminal = StackOperationTerminal(recordingConsole(output), root, "Rebase whole stack")
        val runner = ProcessRunner()
        val result = runner.withStackLog(terminal::append) {
            runner.run(root, listOf("/bin/sh", "-c", "echo layer; echo layer; echo warning >&2"), onLine = terminal::append)
        }
        terminal.finish(stackSuccessFeedback("Rebase whole stack", result.stdout + result.stderr, false))
        assertEquals(2, output.lines().count { it == "layer" })
        assertEquals(1, output.lines().count { it == "warning" })
        assertContains(output, "Stack rebase finished")
    }

    @Test fun `push preserves final only messages and unstack does not replay commands`() {
        val output = StringBuilder()
        val console = recordingConsole(output)
        val push = StackOperationTerminal(console, root, "Pushing stack")
        push.append("Published")
        push.finish(stackSubmissionFeedback(StackSubmissionResult("Published\nReady for review", listOf("Partial update")), false))
        for (line in listOf("Published", "Ready for review", "Partial update")) assertEquals(1, output.lines().count { it == line })
        val removal = StackOperationTerminal(console, root, "Unstacking")
        removal.append("$ gh stack unstack")
        removal.finish(stackRemovalFeedback(StackRemovalResult(true, listOf("$ gh stack unstack"))))
        assertEquals(1, output.lines().count { it == "$ gh stack unstack" })
    }

    @Test fun `failure retains stderr once and adds exit status and recovery instructions`() {
        val output = StringBuilder()
        val terminal = StackOperationTerminal(recordingConsole(output), root, "Sync stack")
        terminal.append("Network error")
        terminal.finish(stackFailureFeedback("Sync stack", IllegalStateException("Sync failed (exit 1).\nNetwork error"), true))
        assertEquals(1, output.lines().count { it == "Network error" })
        assertContains(output, "exit 1")
        assertContains(output, "Continue rebase")
    }

    @Test fun `starting another operation clears the same console and completion stops accepting output`() {
        val output = StringBuilder()
        val console = recordingConsole(output)
        val first = StackOperationTerminal(console, root, "Rebasing stack")
        first.append("Rebasing layer one")
        first.finish("Rebase completed")
        assertContains(output, "Rebase completed")
        assertContains(output, "Rebasing layer one")

        val second = StackOperationTerminal(console, root, "Syncing stack")
        assertFalse("Rebas" in output)
        first.append("Late output from rebase")
        second.append("Fetching…")
        second.finish("Sync completed")
        second.append("Late output from sync")

        assertContains(output, "Syncing stack")
        assertContains(output, "Fetching…")
        assertContains(output, "Sync completed")
        assertFalse("Late output" in output)
    }

    @Test fun `scoped stderr progress retains command result and does not leak to later commands`() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")))
        val runner = ProcessRunner()
        val stderr = mutableListOf<String>()
        val result = runner.withStackLog({ synchronized(stderr) { stderr.add(it) } }) {
            runner.run(root, listOf("/bin/sh", "-c", "echo output; echo progress >&2; exit 1"))
        }
        assertEquals(1, result.code)
        assertEquals("output\n", result.stdout)
        assertEquals("progress\n", result.stderr)
        assertEquals(listOf("progress"), stderr)
        runner.run(root, listOf("/bin/sh", "-c", "echo unrelated >&2"))
        assertEquals(listOf("progress"), stderr)
    }

    @Test fun `checkout logs command stdout and errors without exposing internal reads`() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")))
        val fake = Files.writeString(root.resolve("fake-gh"), "#!/bin/sh\necho progress\necho failure >&2\nexit 1\n")
        fake.toFile().setExecutable(true)
        val runner = ProcessRunner { mapOf("gh" to fake.toString()) }
        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        runner.withStackLog({ lines.add(it) }) {
            runner.run(root, listOf("gh", "stack", "checkout", "feature/test"))
            runner.run(root, listOf("gh", "api", "internal"))
        }
        assertEquals("$ gh stack checkout feature/test", lines.first())
        assertEquals(1, lines.count { it == "progress" })
        assertContains(lines, "failure")
        assertTrue(lines.none { it.contains("internal") })
    }
}
