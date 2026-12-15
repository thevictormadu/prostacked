package dev.prostacked.core

import com.google.gson.JsonParser
import dev.prostacked.settings.ReviewContextSettings
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class ReviewOptionsTest {
    @TempDir lateinit var root: Path

    @Test fun `read model identifiers from both CLI protocols`() {
        val codex = JsonParser.parseString("""{"data":[{"id":"model-a"},{"id":"hidden","hidden":true},{"id":"model-a"}]}""").obj()
        val copilot = JsonParser.parseString("""{"models":{"availableModels":[{"modelId":"model-b","name":"Model B"}]}}""").obj()
        assertEquals(listOf("model-a"), modelIds(AiProvider.CODEX, codex))
        assertEquals(listOf("model-b"), modelIds(AiProvider.COPILOT, copilot))
        assertTrue(modelIds(AiProvider.CODEX, objectOf()).isEmpty())
    }

    @Test fun `missing provider does not change the selected provider`() {
        val runner = ProcessRunner { mapOf("codex" to root.resolve("missing").toString(), "copilot" to "/bin/sh") }
        assertFalse(runner.providerInstalled(AiProvider.CODEX))
        assertTrue(runner.providerInstalled(AiProvider.COPILOT))
    }

    @Test fun `folder context expands only visible regular files and survives saving`() {
        val project = Files.createDirectory(root.resolve("project"))
        val file = Files.writeString(project.resolve("brief.md"), "brief")
        val other = Files.writeString(root.resolve("external.txt"), "external")
        Files.writeString(project.resolve(".env"), "ignored")
        Files.createSymbolicLink(project.resolve("outside.txt"), other)
        val selected = reviewContextFiles(listOf(project, file), project, emptyList())
        assertEquals(listOf(file.toRealPath().toString()), selected)
        assertFails { reviewContextFiles(listOf(other), project, selected) }
        val both = reviewContextFiles(listOf(other), null, selected)
        val settings = ReviewContextSettings()
        settings.setPaths("repo", 1, both)
        assertEquals(both, settings.paths("repo", 1))
        settings.setPaths("repo", 1, emptyList())
        assertTrue(settings.paths("repo", 1).isEmpty())
    }
}
