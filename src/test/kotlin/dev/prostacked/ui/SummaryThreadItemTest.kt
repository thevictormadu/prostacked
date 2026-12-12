package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Component
import java.awt.Container
import java.nio.file.Path
import javax.swing.JEditorPane
import javax.swing.JLabel
import javax.swing.SwingUtilities
import kotlin.test.*

class SummaryThreadItemTest {
    @Test fun `original comment leads and replies are initially collapsed with explicit statuses`() {
        SwingUtilities.invokeAndWait {
            val state = DemoData.state(Path.of("/demo"))
            val thread = DemoData.snapshot(state.pulls.first()).threads.first()
            val original = thread.comments.first().copy(body = "Original feedback")
            val reply = original.copy(id = original.id + 1, body = "Follow-up reply")
            val view = summaryThreadItem(thread.copy(outdated = true, resolved = true, comments = listOf(original, reply))) {}
            fun descendants(c: Container): List<Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
            val components = descendants(view)
            val bodies = components.filterIsInstance<JEditorPane>()
            assertTrue(bodies.first().text.contains("Original feedback"))
            assertTrue(bodies.last().text.contains("Follow-up reply"))
            assertTrue(generateSequence(bodies.last().parent) { it.parent }.any { !it.isVisible })
            val labels = components.filterIsInstance<JLabel>().map { it.text }
            assertContains(labels, "OUTDATED"); assertContains(labels, "RESOLVED")
        }
    }
}
