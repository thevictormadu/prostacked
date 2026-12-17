package dev.prostacked.ui

import dev.prostacked.core.CreationOption
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities
import kotlin.test.*

class CreationPickerPanelTest {
    @Test fun `checkbox choices survive filtering and user and team identities stay distinct`() {
        SwingUtilities.invokeAndWait {
            val choices = listOf(CreationOption("alex", "@alex"), CreationOption("alex", "acme/alex · Team", true), CreationOption("sam", "@sam"))
            var selected = emptySet<String>(); var closed = false
            val panel = CreationPickerPanel(choices, selected, true, { selected = it }, { closed = true })
            panel.toggle(0)
            panel.search.text = "Team"; panel.toggle(0)
            assertEquals(setOf("item:alex", "team:alex"), selected)
            panel.search.text = "@sam"; panel.toggle(0)
            assertEquals(setOf("item:alex", "team:alex", "item:sam"), selected)
            assertFalse(closed)
            panel.search.text = ""; panel.toggle(0)
            assertEquals(setOf("team:alex", "item:sam"), selected)
        }
    }
    @Test fun `branch selection closes immediately and supports searching nested branch names`() {
        SwingUtilities.invokeAndWait {
            var chosen = emptySet<String>(); var closed = false
            val panel = CreationPickerPanel(listOf(CreationOption("refs/heads/main", "main"), CreationOption("refs/heads/feature/api", "feature/api")), emptySet(), false,
                { chosen = it }, { closed = true })
            panel.search.text = "api"; panel.toggle(0)
            assertEquals(setOf("item:refs/heads/feature/api"), chosen); assertTrue(closed)
        }
    }
    @Test fun `branch popup preselects the current branch and filters by name`() {
        val main = dev.prostacked.core.CreationBranch("main", "refs/heads/main", true)
        val api = dev.prostacked.core.CreationBranch("feature/api", "refs/heads/feature/api", true)
        var chosen: dev.prostacked.core.CreationBranch? = null
        val step = branchPopupStep("Head branch", listOf(main, api), api) { chosen = it }
        assertEquals("Head branch", step.title)
        assertEquals(1, step.defaultOptionIndex)
        assertEquals("feature/api", step.getTextFor(api))
        assertTrue(step.isSpeedSearchEnabled)
        assertEquals(0, branchPopupStep("Base branch", listOf(main, api), null) {}.defaultOptionIndex)
        step.onChosen(api, true)
        step.finalRunnable?.run()
        assertEquals(api, chosen)
    }
}
