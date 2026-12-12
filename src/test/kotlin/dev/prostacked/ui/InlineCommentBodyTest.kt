package dev.prostacked.ui

import dev.prostacked.core.DiffSide
import dev.prostacked.core.LineAnchor
import org.junit.jupiter.api.Test
import kotlin.test.*

class InlineCommentBodyTest {
    private val anchor = LineAnchor("head", "Auth.cs", DiffSide.RIGHT, 15, 16)

    @Test fun `suggestions preserve surrounding prose and show original and replacement lines`() {
        val html = inlineCommentHtml("Before.\n\n```suggestion\n    new();\n    next();\n```\n\nAfter.", "    old();\n    next();", anchor)
        assertTrue(html.indexOf("Before.") < html.indexOf("Suggested change"))
        assertTrue(html.indexOf("old();") < html.indexOf("new();"))
        assertTrue(html.indexOf("new();") < html.indexOf("After."))
        assertTrue("lines 15–16" in html)
        assertTrue("&nbsp;&nbsp;&nbsp;&nbsp;new();" in html)
        assertEquals(4, Regex("<tr bgcolor=").findAll(html).count())
    }

    @Test fun `code is escaped and ordinary fences do not become suggestions`() {
        val html = inlineCommentHtml("```suggestion\n<script>alert(1)</script>\n```\n\n```kotlin\nprintln(1)\n```", "<Old />", anchor)
        assertFalse("<script>" in html)
        assertTrue("&lt;script&gt;" in html)
        assertTrue("&lt;Old&nbsp;/&gt;" in html)
        assertEquals(1, Regex("Suggested change").findAll(html).count())
        assertTrue("<pre><code>println(1)" in html)
    }

    @Test fun `missing original code is explicit and multiple suggestions stay ordered`() {
        val html = inlineCommentHtml("```suggestion\nfirst\n```\n\nMiddle\n\n```suggestion\nsecond\n```", null, anchor)
        assertTrue("Original code unavailable" in html)
        assertTrue(html.indexOf("first") < html.indexOf("Middle"))
        assertTrue(html.indexOf("Middle") < html.indexOf("second"))
        assertEquals(2, Regex("<tr bgcolor=").findAll(html).count())
    }

    @Test fun `publication markers stay hidden while code examples are preserved`() {
        val marker = "<!-- prostacked:1234-abcd -->"
        assertFalse("prostacked:" in inlineCommentHtml("Published comment\n\n$marker", null, anchor))
        assertTrue("prostacked:" in inlineCommentHtml("```text\n$marker\n```", null, anchor))
    }
}
