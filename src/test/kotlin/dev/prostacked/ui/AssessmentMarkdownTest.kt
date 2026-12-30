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
    @Test fun `a finding in another layer leads with the next step and cites the layer`() {
        val finding = dev.prostacked.core.StackFinding("feature/my_fix", 143, "a.kt", 7, above = true, fixed = true)
        val html = inlineCommentHtml(assessmentMarkdown(Assessment("thread", "Fixed in a layer above", "Reason", emptyList(),
            layer = finding, uncheckedLayers = listOf("top: its commits aren't available"))), null, null)
        assertTrue(html.indexOf("merges before PR #143 (feature/my_fix)") in 0 until html.indexOf("Reason"))
        assertContains(html, "<code>feature/my_fix · a.kt:7</code>"); assertContains(html, "Layers not checked")
        assertEquals("Open PR #143", layerActionText(finding))
        assertEquals("Open stack", layerActionText(finding.copy(above = false)), "A fix below needs a rebase")
        assertEquals("Open PR #143", layerActionText(finding.copy(above = false, fixed = false)))
        assertEquals("Open stack", layerActionText(finding.copy(pr = null)))
    }
}
