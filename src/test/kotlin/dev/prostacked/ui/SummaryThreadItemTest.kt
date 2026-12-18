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
            assertContains(labels, "Outdated"); assertContains(labels, "Resolved")
        }
    }
    @Test fun `activity headers read as one line with relative dates and exact tooltips`() {
        SwingUtilities.invokeAndWait {
            val now = java.time.Instant.now().minus(java.time.Duration.ofDays(2))
            val header = activityHeader("alex", null, "requested changes", now.toString())
            fun descendants(c: Container): List<Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
            val line = descendants(header).filterIsInstance<com.intellij.ui.SimpleColoredComponent>().single()
            assertEquals("alex requested changes", line.getCharSequence(false).toString())
            val date = descendants(header).filterIsInstance<JLabel>().single()
            assertEquals(relativeDate(now.toEpochMilli()), date.text)
            assertEquals(exactDate(now.toEpochMilli()), date.toolTipText)
        }
    }
    @Test fun `date-only and unparseable timestamps degrade gracefully`() {
        assertEquals(relativeDate(createdMillis("2026-12-12")!!), friendlyDate("2026-12-12"))
        assertEquals("yesterday-ish", friendlyDate("yesterday-ish"))
        assertEquals("", friendlyDate(null))
    }
}
