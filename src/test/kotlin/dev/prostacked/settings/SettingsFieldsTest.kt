package dev.prostacked.settings

import java.nio.file.Files
import org.junit.jupiter.api.Test
import kotlin.test.*

class SettingsFieldsTest {
    @Test fun `path problems flag missing folders and non-executables but allow blank`() {
        val dir = Files.createTempDirectory("ps")
        val plain = Files.createFile(dir.resolve("plain")).toFile()
        val exe = Files.createFile(dir.resolve("exe")).toFile().apply { setExecutable(true) }
        assertNull(pathProblem("  "))
        assertNull(pathProblem(exe.path))
        assertEquals("File not found", pathProblem(dir.resolve("missing").toString()))
        assertNotNull(pathProblem(dir.toString()))
        assertEquals("File is not executable", pathProblem(plain.path))
        dir.toFile().deleteRecursively()
    }
}
