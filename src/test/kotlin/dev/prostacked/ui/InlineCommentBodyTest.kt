package dev.prostacked.ui

import dev.prostacked.core.DiffSide
import dev.prostacked.core.LineAnchor
import org.junit.jupiter.api.Test
import kotlin.test.*

class InlineCommentBodyTest {
    private val anchor = LineAnchor("head", "Auth.cs", DiffSide.RIGHT, 15, 16)

    @Test fun `suggestions preserve surrounding prose and show original and replacement lines`() {
        val html = inlineCommentHtml("Before.\n\n```suggestion\n    new();\n    next();\n```\n\nAfter.", "    old();\n    next();", anchor)
        val plain = html.replace(Regex("</?span[^>]*>"), "")
        assertTrue(html.indexOf("Before.") < html.indexOf("Suggested change"))
        assertTrue(plain.indexOf("old();") < plain.indexOf("new();"))
        assertTrue(plain.indexOf("new();") < plain.indexOf("After."))
        assertTrue("lines 15–16" in html)
        assertTrue("&nbsp;&nbsp;&nbsp;&nbsp;new();" in plain)
        assertEquals(1, Regex("next\\(").findAll(html).count())
        assertEquals(2, Regex("<tr bgcolor=").findAll(html).count())
    }

    @Test fun `code is escaped and ordinary fences do not become suggestions`() {
        val html = inlineCommentHtml("```suggestion\n<script>alert(1)</script>\n```\n\n```kotlin\nprintln(1)\n```", "<Old />", anchor)
        val plain = html.replace(Regex("</?span[^>]*>"), "")
        assertFalse("<script>" in html)
        assertTrue("&lt;script&gt;" in plain)
        assertTrue("&lt;Old&nbsp;/&gt;" in plain)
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

    @Test fun `only changed tokens are highlighted and shifted lines remain context`() {
        val html = inlineCommentHtml(suggestionMarkdown("first\ncheck = Checkout()\nlast"), "first\ncheckout = Checkout()\nlast", anchor)
        assertTrue("<span class='removed'>checkout</span>" in html)
        assertTrue("<span class='added'>check</span>" in html)
        assertFalse("<code>" in html)
        assertEquals(1, Regex("first").findAll(html).count())
        val insertion = inlineCommentHtml(suggestionMarkdown("first\nextra\nlast"), "first\nlast", anchor)
        assertEquals(1, Regex("<tr bgcolor=").findAll(insertion).count())
        assertFalse("−" in insertion)
    }

    @Test fun `publication markers stay hidden while code examples are preserved`() {
        val marker = "<!-- prostacked:1234-abcd -->"
        assertFalse("prostacked:" in inlineCommentHtml("Published comment\n\n$marker", null, anchor))
        assertTrue("prostacked:" in inlineCommentHtml("```text\n$marker\n```", null, anchor))
    }
}
