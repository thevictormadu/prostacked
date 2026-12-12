package dev.prostacked.ui

import org.junit.jupiter.api.Test
import kotlin.test.*

class GitHubMarkdownHtmlTest {
    @Test fun `stack footer renders subscript and browser links instead of raw markup`() {
        val html = githubMarkdownHtml("<sub>Stack created with <a href=\"https://github.com/github/gh-stack\">GitHub Stacks CLI</a> • <a href=\"https://gh.io/stacks-feedback\">Give Feedback 💬</a></sub>")
        assertContains(html, "<sub>Stack created")
        assertContains(html, "<a href=\"https://github.com/github/gh-stack\">GitHub Stacks CLI</a>")
        assertContains(html, "Give Feedback 💬</a></sub>")
        assertFalse(html.contains("&lt;sub&gt;"))
    }
    @Test fun `unsafe HTML remains inert and code examples keep their literal tags`() {
        val html = githubMarkdownHtml("<script>alert('x')</script>\n\n<a href=\"javascript:alert(1)\">bad</a> <img src=\"https://example.com/track\">\n\n[bad](javascript:alert(1))\n\n```html\n<sub>literal</sub>\n```")
        assertFalse(html.contains("<script>")); assertFalse(html.contains("<img"))
        assertFalse(html.contains("href=\"javascript:"))
        assertContains(html, "&lt;sub&gt;literal&lt;/sub&gt;")
        assertFalse(safeGitHubHtml("<a href=\"jav&#97;script:alert(1)\">bad</a>").contains("href="))
        assertFalse(safeGitHubHtml("<sub onclick=\"bad()\">text</sub>").contains("<sub onclick"))
    }
    @Test fun `hidden metadata stays hidden while Markdown and link query strings survive`() {
        val html = githubMarkdownHtml("**Heading**\n\n<!-- prostacked:receipt-1 -->\n\n<a href='https://example.com/?a=1&amp;b=2'>Details</a>")
        assertContains(html, "<strong>Heading</strong>")
        assertFalse(html.contains("receipt-1"))
        assertContains(html, "href=\"https://example.com/?a=1&amp;b=2\"")
    }
}
