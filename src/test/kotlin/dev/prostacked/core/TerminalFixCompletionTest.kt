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
}
