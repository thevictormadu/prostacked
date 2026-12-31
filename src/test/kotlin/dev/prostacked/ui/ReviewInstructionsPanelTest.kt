package dev.prostacked.ui

import com.intellij.ui.components.JBCheckBox
import dev.prostacked.settings.RepositoryReviewSettings
import dev.prostacked.settings.ReviewContextSettings
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities
import kotlin.test.*

class ReviewInstructionsPanelTest {
    @Test fun `each scope keeps its own text and a dot marks what is included`() {
        SwingUtilities.invokeAndWait {
            var changes = 0
            val titles = mapOf(InstructionScope.RUN to "This PR", InstructionScope.REPOSITORY to "Every PR in this repo")
            val tabs = ReviewInstructionTabs(titles, mapOf(InstructionScope.REPOSITORY to "Check logs"), titles) { changes++ }
            assertEquals(listOf("This PR", "Every PR in this repo •"), (0 until tabs.tabCount).map(tabs::getTitleAt))
            tabs.area.text = " Ticket "; assertTrue(changes > 0); assertEquals("This PR •", tabs.getTitleAt(0))
            tabs.selectedIndex = 1; assertEquals("Check logs", tabs.area.text)
            assertEquals("Ticket", tabs.text(InstructionScope.RUN)); assertEquals("", tabs.text(InstructionScope.STACK)); assertEquals(16, tabs.totalLength)
        }
    }
    @Test fun `files can be left out and a choice for a file that is not shown is kept`() {
        SwingUtilities.invokeAndWait {
            val summary = InstructionFilesSummary(setOf("web/AGENTS.md", "CLAUDE.md"), "None found")
            assertEquals("Looking for instruction files…", summary.label.text)
            summary.show(listOf("AGENTS.md", "CLAUDE.md")); summary.ownInstructions(true)
            assertEquals("Follows your repository instructions, AGENTS.md", summary.label.text)
            val boxes = summary.choices.components.filterIsInstance<JBCheckBox>(); assertEquals(listOf(true, false), boxes.map { it.isSelected })
            boxes.forEach { it.doClick() }
            assertEquals(setOf("web/AGENTS.md", "AGENTS.md"), summary.excluded()); assertEquals("Follows your repository instructions, CLAUDE.md", summary.label.text)
            InstructionFilesSummary(emptySet(), "None found").apply { show(emptyList()); assertEquals("None found", label.text); assertFalse(choices.isVisible) }
        }
    }
    @Test fun `stack text reaches new layers, survives merged ones and can be cleared`() {
        val settings = ReviewContextSettings()
        settings.setStackInstructions("acme/app", listOf(1, 2), "Ticket")
        assertEquals("Ticket", settings.stackInstructions("acme/app", 3, listOf(1, 2, 3)))
        assertEquals("Ticket", settings.stackInstructions("acme/app", 2, listOf(2, 3)))
        assertEquals("", settings.stackInstructions("acme/app", 9, listOf(8, 9))); assertEquals("", settings.stackInstructions("other/app", 1, listOf(1, 2)))
        settings.setStrictScope("acme/app", 1, true); assertTrue(settings.strictScope("acme/app", 1))
        settings.setStackInstructions("acme/app", listOf(1, 2, 3), ""); assertEquals("", settings.stackInstructions("acme/app", 3, listOf(1, 2, 3))); assertFalse(settings.strictScope("acme/app", 1))
        val repository = RepositoryReviewSettings()
        repository.setInstructions("acme/app", "Rules"); repository.setExcluded("acme/app", setOf("b", "a"))
        assertEquals("Rules", repository.instructions("acme/app")); assertEquals(setOf("a", "b"), repository.excluded("acme/app")); assertEquals(emptySet(), repository.excluded("x"))
        repository.setExcluded("acme/app", emptySet()); assertTrue(repository.state.excludedFiles.isEmpty())
    }
}
