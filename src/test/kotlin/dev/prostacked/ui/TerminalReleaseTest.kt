package dev.prostacked.ui

import dev.prostacked.core.AiTerminalCommand
import dev.prostacked.core.FixSession
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.*

class TerminalReleaseTest {
    @TempDir lateinit var root: Path

    @Test fun `terminal connector accepts the process type of the running platform`() {
        assumeTrue(!com.intellij.openapi.util.SystemInfo.isWindows)
        val process = com.intellij.execution.configurations.PtyCommandLine(listOf("/bin/echo", "prostacked-ok"))
            .withConsoleMode(false).createProcess()
        val constructor = ptyConnectorConstructor(process)
        if (constructor != null) {
            assertTrue(constructor.parameterTypes[0].isInstance(process))
            process.destroy()
            return
        }
        // Older platforms only accept PtyProcess; a plain-process fallback must still stream output.
        val connector = ptyConnector(process)
        try {
            val output = StringBuilder(); val buffer = CharArray(256)
            while (!output.contains("prostacked-ok")) {
                val read = connector.read(buffer, 0, buffer.size)
                if (read < 0) break
                output.append(buffer, 0, read)
            }
            assertContains(output, "prostacked-ok")
        } finally { connector.close() }
    }

    @Test fun `fix waits for completion then leaves a working shell with output intact`() {
        assumeTrue(Files.isExecutable(Path.of("/bin/sh")))
        val receipt = root.resolve("fix completion.json")
        val literal = "prompt 'quoted' ; touch injected"
        val provider = listOf("/bin/sh", "-c", """echo "$1"; exec sleep 30""", "fake", literal)
        val command = AiTerminalCommand(root, "Fix", provider, receipt)
        val process = ProcessBuilder(fixSessionCommand(command, listOf("/bin/sh", "-s")))
            .directory(root.toFile()).redirectErrorStream(true).start()
        try {
            val reader = process.inputStream.bufferedReader()
            assertEquals(literal, reader.readLine())
            Files.writeString(receipt, """{"status":"failed"}""")
            assertFalse(process.waitFor(900, TimeUnit.MILLISECONDS))
            assertFalse(Files.exists(FixSession.exitMarker(receipt)))
            Files.writeString(receipt, """{"status":"completed"}""")
            process.outputStream.writer().use { it.write("echo shell-ready\nexit\n") }
            assertTrue(process.waitFor(8, TimeUnit.SECONDS))
            val output = reader.readText()
            assertContains(output, "shell-ready")
            assertTrue(Files.exists(FixSession.exitMarker(receipt)))
            assertFalse(Files.exists(root.resolve("injected")))
        } finally { process.destroy() }
    }

}
