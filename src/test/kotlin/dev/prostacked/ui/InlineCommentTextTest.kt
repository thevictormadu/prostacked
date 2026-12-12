package dev.prostacked.ui

import org.junit.jupiter.api.Test
import kotlin.test.*

class InlineCommentTextTest {
    @Test fun `selection excludes a trailing newline and supports reverse selection`() {
        val text = "first\nsecond\nthird"
        fun lineAt(offset: Int) = text.take(offset).count { it == '\n' }
        assertEquals(0..1, selectedLineRange(0, 13, ::lineAt))
        assertEquals(0..1, selectedLineRange(13, 0, ::lineAt))
        assertEquals(1..1, selectedLineRange(7, 10, ::lineAt))
    }
    @Test fun `suggestions preserve selected code and escape embedded code fences`() {
        val code = "  first();\n\tsecond();"
        assertEquals("```suggestion\n$code\n```", suggestionMarkdown(code))
        assertEquals("````suggestion\n```\n````", suggestionMarkdown("```"))
    }
}
