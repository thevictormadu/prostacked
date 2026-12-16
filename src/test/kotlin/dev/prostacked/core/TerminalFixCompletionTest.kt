package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class TerminalFixCompletionTest {
    @TempDir lateinit var directory: Path
    @Test fun `only explicit valid receipts finish a fix`() {
        val receipt = directory.resolve("fix-completion.json")
        assertNull(terminalFixOutcome(receipt))
        Files.writeString(receipt, "{\"status\":")
        assertNull(terminalFixOutcome(receipt))
        Files.writeString(receipt, "{\"status\":\"working\"}")
        assertNull(terminalFixOutcome(receipt))
        Files.writeString(receipt, "{\"status\":\"completed\"}")
        assertEquals("completed", terminalFixOutcome(receipt))
        Files.writeString(receipt, "{\"status\":\"failed\"}")
        assertEquals("failed", terminalFixOutcome(receipt))
    }

    @Test fun `receipt preserves summary files validation and unresolved work`() {
        val receipt = directory.resolve("summary.json")
        Files.writeString(receipt, """{"status":"completed","summary":"Guarded selection updates.","files":["view.cs"],"validation":["dotnet test: failed (one assertion)"],"unresolved":["Investigate the remaining assertion"]}""")
        val summary = assertNotNull(terminalFixSummary(receipt))
        assertEquals("Guarded selection updates.", summary.summary)
        assertEquals(listOf("view.cs"), summary.files)
        assertEquals(listOf("dotnet test: failed (one assertion)"), summary.validation)
        assertEquals(listOf("Investigate the remaining assertion"), summary.unresolved)
    }
    @Test fun `legacy receipts do not invent validation or summary`() {
        val receipt = directory.resolve("legacy.json")
        Files.writeString(receipt, """{"status":"completed"}""")
        val summary = assertNotNull(terminalFixSummary(receipt))
        assertTrue(summary.validation.isEmpty())
        assertContains(summary.summary, "No summary")
        Files.writeString(receipt, "x".repeat(65537))
        assertNull(terminalFixSummary(receipt))
    }
}
