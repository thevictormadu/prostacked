package dev.prostacked.ui

import org.junit.jupiter.api.Test
import kotlin.test.*

class GitHubMarkdownHtmlTest {
    @Test fun `release notes render HTML headings and decode text entities once`() {
        val notes = """
            <details><summary>Release notes</summary>

            <h2>9.9.4</h2>
            <p>Fixes &amp; improvements</p>
            <h2>Upgrade instructions</h2>
            <pre><code>./gradlew :wrapper &amp;&amp; ./gradlew :wrapper</code></pre>

            </details>
        """.trimIndent()
        val html = githubMarkdownHtml(notes)
        assertContains(html, "<h2>9.9.4</h2>")
        assertContains(html, "<h2>Upgrade instructions</h2>")
        assertContains(html, "Fixes &amp; improvements")
        assertContains(html, ":wrapper &amp;&amp; ./gradlew")
        assertFalse("&amp;amp;" in html)
        assertEquals("&lt;script&gt;", safeGitHubHtml("&lt;script&gt;"))
        assertEquals("&amp;amp;", safeGitHubHtml("&amp;amp;"))
        val code = githubMarkdownHtml("```html\n<h2>Literal</h2> &amp;\n```")
        assertContains(code, "&lt;h2&gt;Literal&lt;/h2&gt; &amp;amp;")
    }
    @Test fun `Copilot review expands details renders severity and parses tables`() {
        val html = githubMarkdownHtml("""
            <details open><summary>4 open issues</summary>

            - <picture><source media="dark" srcset="https://example.com/high.svg"><img src="https://example.com/high.png" alt="High severity" width="62"></picture> [Fix configuration](https://github.com/acme/app/pull/1) · New

            </details><details><summary>What changed in this PR</summary>

            | File | Description |
            | --- | --- |
            | `app.yml` | Fix configuration |

            </details>
        """.trimIndent())
        assertContains(html, "<strong>4 open issues</strong>")
        assertContains(html, "alt=\"High severity\"")
        assertContains(html, "<table>"); assertContains(html, "<th>File</th>")
        assertContains(html, "<code>app.yml</code>")
        assertContains(html, "href=\"https://github.com/acme/app/pull/1\"")
        for (raw in listOf("&lt;details", "&lt;summary", "&lt;picture", "srcset")) assertFalse(raw in html, raw)
    }
    @Test fun `incomplete disclosure markup cannot recurse and code examples remain literal`() {
        assertContains(githubMarkdownHtml("<summary>Unclosed\n\nBody"), "Unclosed")
        val code = githubMarkdownHtml("```html\n<details><summary>Example</summary></details>\n```")
        assertContains(code, "&lt;details&gt;")
    }
    @Test fun `stack footer renders subscript and browser links instead of raw markup`() {
        val html = githubMarkdownHtml("<sub>Stack created with <a href=\"https://github.com/github/gh-stack\">GitHub Stacks CLI</a> • <a href=\"https://gh.io/stacks-feedback\">Give Feedback 💬</a></sub>")
        assertContains(html, "<sub>Stack created")
        assertContains(html, "<a href=\"https://github.com/github/gh-stack\">GitHub Stacks CLI</a>")
        assertContains(html, "Give Feedback 💬</a></sub>")
        assertFalse(html.contains("&lt;sub&gt;"))
    }
    @Test fun `unsafe HTML remains inert and code examples keep their literal tags`() {
        val html = githubMarkdownHtml("<script>alert('x')</script>\n\n<a href=\"javascript:alert(1)\">bad</a> <img src=\"https://example.com/track\">\n\n[bad](javascript:alert(1))\n\n```html\n<sub>literal</sub>\n```")
        assertFalse(html.contains("<script>")); assertContains(html, "<img src=\"https://example.com/track\"")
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

    @Test fun `images retain source and alt but reject local files and event handlers`() {
        val markdown = "![Quality gate passed](https://example.com/passed.svg)"
        for (html in listOf(githubMarkdownHtml(markdown), inlineCommentHtml(markdown, null, null))) {
            assertContains(html, "src=\"https://example.com/passed.svg\"")
            assertContains(html, "alt=\"Quality gate passed\"")
            assertFalse("[image]" in html)
        }
        assertEquals("Private", safeMarkdownImage("<img src='file:///private/data' alt='Private'>"))
        assertFalse("onerror" in safeMarkdownImage("<img src='https://example.com/a.png' alt='Badge' onerror='bad()'>"))
    }
    @Test fun `emoji shortcodes render in prose but not in code`() {
        val html = githubMarkdownHtml(":white_check_mark: Looks good :unknown_code: `:x:`")
        assertContains(html, "✅ Looks good :unknown_code:")
        assertContains(html, "<code>:x:</code>")
        assertEquals("🚀 Ship it", markdownExcerptRuns(":rocket: Ship it").joinToString("") { it.text })
    }
}
