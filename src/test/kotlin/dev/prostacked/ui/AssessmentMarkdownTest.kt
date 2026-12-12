package dev.prostacked.ui

import dev.prostacked.core.Assessment
import org.junit.jupiter.api.Test
import kotlin.test.*

class AssessmentMarkdownTest {
    @Test fun `assessment formats prose code lists links and evidence as Markdown`() {
        val assessment = Assessment("thread", "Recommended fix",
            "The **claim applies** to `Checkout.submit`.\n\n- Preserve the original order\n- Reject mismatched inputs\n\n```python\nreturn existing_order\n```\n\n[Reference](https://example.com/review)",
            listOf("checkout.py:9–12", "tests/test_checkout.py:11"), "Reply")
        val html = inlineCommentHtml(assessmentMarkdown(assessment), null, null)
        listOf("<strong>claim applies</strong>", "<code>Checkout.submit</code>", "<ul>", "<li>", "<pre><code>return existing_order",
            "href=\"https://example.com/review\"", "<strong>Evidence</strong>", "<code>checkout.py:9–12</code>").forEach { assertContains(html, it) }
        assertFalse(html.contains("**claim applies**"))
    }
    @Test fun `assessment escapes HTML and treats evidence containing backticks as code`() {
        val assessment = Assessment("thread", "Needs context", "<script>alert('x')</script>\n\n[bad](javascript:alert(1))",
            listOf("path`name.py:2"), "Reply")
        val html = inlineCommentHtml(assessmentMarkdown(assessment), null, null)
        assertFalse(html.contains("<script>")); assertFalse(html.contains("href=\"javascript:"))
        assertContains(html, "<code>path`name.py:2</code>")
        assertFalse(assessmentMarkdown(assessment.copy(evidence = emptyList())).contains("**Evidence**"))
    }
}
