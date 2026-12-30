package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Container
import java.nio.file.Path
import javax.swing.*
import kotlin.test.*

class QuoteReplyTest {
    @Test fun `quoting a whole comment keeps its Markdown and drops the publication receipt`() {
        assertEquals("> Use `List<T>` and **check** it.\n>\n> - one\n> - two",
            quoteMarkdown("Use `List<T>` and **check** it.\r\n\r\n- one\r\n- two\n\n<!-- prostacked:1234-abcd -->", null))
        assertEquals("> > Earlier\n>\n> Answer", quoteMarkdown("> Earlier\n\nAnswer\n", "  \n"))
    }

    @Test fun `quoting a selection escapes symbols GitHub would interpret`() {
        assertEquals("> return List\\<T\\> for fixture-groups and snake_case", quoteMarkdown("ignored", "\nreturn List<T> for\u00a0fixture-groups and snake_case\n"))
        assertEquals("> \\# not a heading\n> \\- not a list\n> 1\\. not a number\n> \\_private\\_ \\*x\\*",
            quoteMarkdown("ignored", "# not a heading\n- not a list\n1. not a number\n_private_ *x*"))
        assertEquals("> 1.5 seconds, -3 degrees", quoteMarkdown("ignored", "1.5 seconds, -3 degrees"))
    }

    @Test fun `a quote never replaces or splits text already written`() {
        assertEquals("> Q\n\n" to 5, insertQuote("", 0, "> Q"))
        val (end, caret) = insertQuote("First answer.", 5, "> Q")
        assertEquals("First answer.\n\n> Q\n\n", end); assertEquals(end.length, caret)
        val (middle, position) = insertQuote("One.\n\nTwo.", 2, "> Q")
        assertEquals("One.\n\n> Q\n\n\n\nTwo.", middle)
        assertEquals("One.\n\n> Q\n\n", middle.substring(0, position))
    }

    @Test fun `the editor keeps what was written and saves the quote with the reply`() {
        SwingUtilities.invokeAndWait {
            val saves = mutableListOf<ReviewDraft>()
            val draft = ReviewDraft(account = "me", repo = "acme/app", pr = 7, kind = DraftKind.GENERAL, body = "")
            val card = InlineCommentCard(draft, { null }, true, saves::add, {}, { null }, {})
            val editor = descendants(card).filterIsInstance<JTextArea>().single()
            card.quote("> First"); editor.insert("Yes.", editor.caretPosition)
            card.quote("> Second"); editor.insert("No.", editor.caretPosition)
            descendants(card).filterIsInstance<AbstractButton>().first { it.text == "Save draft" }.doClick()
            assertEquals("> First\n\nYes.\n\n> Second\n\nNo.", saves.single().body.trimEnd())
            assertFalse(card.isEditing)
        }
    }

    @Test fun `only comments and reviews with text offer quote reply`() {
        SwingUtilities.invokeAndWait {
            val snapshot = DemoData.snapshot(DemoData.state(Path.of("/demo")).pulls.first())
            fun event(kind: String, body: String) = PullRequestActivity(kind + body.length, kind, "sam", "2026-12-12T08:00:00Z", kind, body)
            val quotes = mutableListOf<String>()
            val page = reviewActivityPage(snapshot.copy(activity = listOf(event("commented", "Is it **created**?"),
                event("reviewed", "Looks good"), event("reviewed", ""), event("committed", "Message"))), JPanel(), quotes::add) {}
            val links = descendants(page as Container).filterIsInstance<AbstractButton>().filter { it.text == "Quote reply" }
            assertEquals(2, links.size)
            links.forEach { it.doClick() }
            assertEquals(listOf("> Is it **created**?", "> Looks good"), quotes)
        }
    }

    private fun descendants(root: Container): List<java.awt.Component> =
        root.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
}
