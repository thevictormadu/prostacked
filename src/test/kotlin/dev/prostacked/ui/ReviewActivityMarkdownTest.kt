package dev.prostacked.ui

import java.awt.Container
import java.nio.file.Path
import javax.swing.JEditorPane
import javax.swing.JPanel
import javax.swing.SwingUtilities
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReviewActivityMarkdownTest {
    @Test fun `review conversations and activity hide publication receipts but retain comment text`() {
        SwingUtilities.invokeAndWait {
            val pr = DemoData.state(Path.of("/demo")).pulls.first()
            val snapshot = DemoData.snapshot(pr)
            val marker = "<!-- prostacked:fae4b2c2-a21f-4dc5-b26b-a3ab34f7b547 -->"
            val published = "**Visible review text**\n\n$marker"
            val page = reviewActivityPage(snapshot.copy(
                threads = snapshot.threads.map { thread -> thread.copy(
                    comments = thread.comments.map { it.copy(body = published) }) },
                activity = snapshot.activity?.map { it.copy(body = published) },
                conversation = snapshot.conversation.map { it.copy(body = published) },
            ), JPanel()) {}
            fun panes(root: Container): List<JEditorPane> = root.components.flatMap {
                (if (it is JEditorPane) listOf(it) else emptyList()) +
                    (if (it is Container) panes(it) else emptyList())
            }
            val html = panes(page).joinToString("\n") { it.text }
            assertTrue("Visible review text" in html)
            assertFalse("prostacked:" in html)
        }
    }

    @Test fun `summary retains marker examples in code and escapes arbitrary HTML`() {
        SwingUtilities.invokeAndWait {
            val html = markdownView("```text\n<!-- prostacked:1234-abcd -->\n```\n\n<script>alert(1)</script>").text
            assertTrue("prostacked:1234-abcd" in html)
            assertFalse("<script>" in html)
            assertTrue("&lt;script&gt;" in html)
        }
    }
}
