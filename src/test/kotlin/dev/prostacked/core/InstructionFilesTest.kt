package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class InstructionFilesTest {
    @TempDir lateinit var temp: Path
    @Test fun `instruction context is independently opt in for project and home`() {
        val root = Files.createDirectories(temp.resolve("project"))
        val home = Files.createDirectories(temp.resolve("home"))
        val codex = Files.createDirectories(home.resolve(".codex"))
        Files.writeString(root.resolve("AGENTS.md"), "Project guidance")
        Files.writeString(codex.resolve("AGENTS.md"), "Home guidance")
        Files.writeString(home.resolve("private.txt"), "Never context")
        assertTrue(instructionFiles(root, ReviewPreferences(), home, codex).isEmpty())
        assertEquals(listOf("Project guidance"), instructionFiles(root, ReviewPreferences(includeProjectInstructions = true), home, codex).map { it.content })
        assertEquals(listOf("Home guidance"), instructionFiles(root, ReviewPreferences(includeHomeInstructions = true), home, codex).map { it.content })
        assertEquals(listOf("Home guidance", "Project guidance"), instructionFiles(root, ReviewPreferences(includeHomeInstructions = true, includeProjectInstructions = true), home, codex).map { it.content })
    }
    @Test fun `scoped project guidance is included while external links and excessive context are rejected`() {
        val root = Files.createDirectories(temp.resolve("project"))
        val folder = Files.createDirectories(root.resolve(".github/instructions"))
        Files.writeString(folder.resolve("tests.instructions.md"), "---\napplyTo: '**/*Test*'\n---\nCheck assertions")
        val elsewhere = Files.writeString(temp.resolve("outside.md"), "External instructions")
        Files.createSymbolicLink(root.resolve("AGENTS.md"), elsewhere)
        val preferences = ReviewPreferences(includeProjectInstructions = true)
        assertEquals(1, instructionFiles(root, preferences).size)
        Files.writeString(folder.resolve("big.instructions.md"), "x".repeat(129 * 1024))
        assertFailsWith<IllegalArgumentException> { instructionFiles(root, preferences) }
    }
}
