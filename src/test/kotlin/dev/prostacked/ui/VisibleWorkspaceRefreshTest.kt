package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.*

class VisibleWorkspaceRefreshTest {
    @Test fun `opening triggers immediate load and hidden construction does not`() {
        SwingUtilities.invokeAndWait {
            var visible = false
            var opened = 0
            val timer = VisibleWorkspaceRefresh(listOf(JPanel()), { true }, {}, {}, { visible }, { opened++ })
            assertEquals(0, opened)
            visible = true; timer.updateVisibility()
            assertEquals(1, opened)
            timer.updateVisibility(); timer.tick()
            assertEquals(1, opened)
            visible = false; timer.updateVisibility()
            visible = true; timer.updateVisibility()
            assertEquals(2, opened)
            timer.dispose(); timer.updateVisibility()
            assertEquals(2, opened)
        }
    }

    @Test fun `minute timer runs only while visible eligible and alive`() {
        SwingUtilities.invokeAndWait {
            var visible = false; var eligible = true; var refreshed = 0; var cancelled = 0
            val surface = JPanel()
            val previousListeners = surface.hierarchyListeners.size
            val timer = VisibleWorkspaceRefresh(listOf(surface), { eligible }, { refreshed++ }, { cancelled++ }, { visible })
            assertEquals(60_000, VisibleWorkspaceRefresh.INTERVAL_MS)
            assertFalse(timer.running)
            timer.tick(); assertEquals(0, refreshed)
            visible = true; timer.updateVisibility(); assertTrue(timer.running)
            timer.tick(); assertEquals(1, refreshed)
            eligible = false; timer.tick(); assertEquals(1, refreshed)
            eligible = true; visible = false; timer.updateVisibility()
            assertFalse(timer.running); assertTrue(cancelled > 0)
            timer.tick(); assertEquals(1, refreshed)
            visible = true; timer.updateVisibility(); timer.tick(); assertEquals(2, refreshed)
            timer.dispose(); assertFalse(timer.running)
            assertEquals(previousListeners, surface.hierarchyListeners.size)
            timer.updateVisibility(); timer.tick(); assertEquals(2, refreshed)
        }
    }

    @Test fun `refresh replaces lists and preserves active review and local UI state`() {
        val state = DemoData.state(Path.of("/tmp/demo"))
        val snapshot = DemoData.snapshot(state.pulls.first())
        val before = state.copy(snapshot = snapshot, selectedDiffPath = snapshot.files.first().path,
            reviewDetails = true, message = "Your draft is saved", revision = 12,
            assessments = mapOf("thread" to Assessment("thread", "Applies", "Reason", emptyList(), "Reply")))
        val pulls = before.pulls.map { it.copy(title = "Updated title") }
        val stacks = before.stacks.map { it.copy(base = "updated-base") }
        val after = refreshedWorkspaceLists(before, before, pulls, stacks)
        assertEquals(before.copy(pulls = pulls, stacks = stacks), after)
        assertSame(snapshot, after.snapshot)
        assertEquals(before.selectedDiffPath, after.selectedDiffPath)
        assertEquals(before.assessments, after.assessments)
    }

    @Test fun `late refresh cannot overwrite newer operations navigation or offline state`() {
        val before = DemoData.state(Path.of("/tmp/demo"))
        val changed = listOf(before.copy(busy = true), before.copy(offline = true), before.copy(revision = 1),
            before.copy(branch = "other"), before.copy(account = "other"), before.copy(repository = null))
        changed.forEach { current ->
            assertSame(current, refreshedWorkspaceLists(before, current, emptyList(), emptyList()))
        }
    }
}
