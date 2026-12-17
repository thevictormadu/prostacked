package dev.prostacked.ui

import java.nio.file.Files
import org.junit.jupiter.api.Test
import kotlin.test.*

class DemoProjectTest {
    @Test fun `demo mode applies only to the configured demo folder`() {
        val demo = Files.createTempDirectory("demo-project")
        val other = Files.createTempDirectory("real-repo")
        try {
            assertTrue(isDemoProject(demo.toString(), demo.toString()))
            assertTrue(isDemoProject("$demo/.", demo.toString()))
            assertFalse(isDemoProject(other.toString(), demo.toString()))
            assertFalse(isDemoProject(demo.toString(), null))
            assertFalse(isDemoProject(demo.toString(), "false"))
            assertTrue(isDemoProject(other.toString(), "true"))
        } finally { demo.toFile().delete(); other.toFile().delete() }
    }
}
