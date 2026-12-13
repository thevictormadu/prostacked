package dev.prostacked.ui

import dev.prostacked.core.ProcessRunner
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import kotlin.test.*

class StackOperationTerminalTest {
    @TempDir lateinit var root: Path

    @Test fun `terminal follower prints all output and exits after completion`() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")))
        val script = root.resolve("follow script.sh")
        val log = root.resolve("operation output.log")
        val done = root.resolve("done")
        Files.writeString(script, StackOperationTerminal.UNIX_FOLLOW)
        Files.writeString(log, "Creating stack…\n")
        val process = ProcessBuilder("/bin/sh", script.toString(), log.toString(), done.toString()).start()
        try {
            Files.writeString(log, "Layer one created\nCompleted\n", StandardOpenOption.APPEND)
            Files.writeString(done, "")
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
            assertEquals(Files.readString(log), process.inputStream.reader().readText())
        } finally { process.destroyForcibly() }
    }

    @Test fun `scoped stderr progress retains command result and does not leak to later commands`() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")))
        val runner = ProcessRunner()
        val stderr = mutableListOf<String>()
        val result = runner.withStderr({ synchronized(stderr) { stderr.add(it) } }) {
            runner.run(root, listOf("/bin/sh", "-c", "echo output; echo progress >&2; exit 1"))
        }
        assertEquals(1, result.code)
        assertEquals("output\n", result.stdout)
        assertEquals("progress\n", result.stderr)
        assertEquals(listOf("progress"), stderr)
        runner.run(root, listOf("/bin/sh", "-c", "echo unrelated >&2"))
        assertEquals(listOf("progress"), stderr)
    }
}
