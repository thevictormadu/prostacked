package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.*

class VisibleWorkspaceRefreshTest {
    @Test fun `visible checks keep the PR timer alive while the inbox is selected`() {
        SwingUtilities.invokeAndWait {
            var toolShowing = true
            var polls = 0
            var cancelled = 0
            val schedule = RefreshSchedule()
            val timer = VisibleWorkspaceRefresh(emptyList(), { true }, { polls++ }, { cancelled++ }, { toolShowing },
                schedule = schedule)
            val editor = object : JPanel() { override fun isShowing() = true }
            val listeners = editor.hierarchyListeners.size
            val stop = timer.watchEditor(editor)
            assertEquals(1, polls)
            toolShowing = false
            timer.updateVisibility()
            timer.tick()
            assertEquals(2, polls)
            assertEquals(0, cancelled)
            schedule.interval = RefreshInterval.OFF
            timer.tick()
            assertEquals(2, polls)
            timer.refreshNow()
            assertEquals(3, polls)
            assertFalse(timer.running)
            schedule.interval = RefreshInterval.MINUTE
            timer.tick()
            assertEquals(4, polls)
            stop()
            timer.refreshNow()
            assertEquals(4, polls)
            assertFalse(timer.running)
            assertEquals(listeners, editor.hierarchyListeners.size)
            timer.dispose()
        }
    }

    @Test fun `check refresh keeps inbox metadata and never applies readiness to another revision`() {
        val pr = DemoData.state(Path.of("/tmp/demo")).pulls.first().copy(checksStatus = "PENDING", commentCount = 7)
        val latest = pr.copy(checksStatus = "SUCCESS", commentCount = null, mergeable = "clean", reviewDecision = "APPROVED")
        val old = DemoData.snapshot(pr).copy(publishedBaseSha = pr.baseSha)
        assertTrue(old.matchesRevision(latest))
        val updated = listOf(pr).withReadiness(latest).single()
        assertEquals("SUCCESS", updated.checksStatus)
        assertEquals(7, updated.commentCount)
        for (other in listOf(latest.copy(headSha = "different"), latest.copy(baseSha = "different"), latest.copy(number = 999))) {
            assertFalse(old.matchesRevision(other))
            assertEquals(pr, listOf(pr).withReadiness(other).single())
        }
    }

    @Test fun `concurrent inbox refresh cannot discard completed checks or roll back list data`() {
        val state = DemoData.state(Path.of("/tmp/demo"))
        val pr = state.pulls.first()
        val old = DemoData.snapshot(pr).copy(publishedBaseSha = pr.baseSha, checks = listOf(CheckResult("CI", "queued", "", "")))
        val expected = state.copy(snapshot = old, showChecks = true)
        val current = expected.copy(pulls = listOf(pr.copy(checksStatus = "SUCCESS", commentCount = 8)))
        val passed = old.copy(checks = listOf(CheckResult("CI", "completed", "success", "")))
        val result = refreshedWorkspaceLists(expected, current, expected.pulls, expected.stacks, passed)
        assertEquals(passed, result.snapshot)
        assertEquals(current.pulls, result.pulls)
        val pushed = current.copy(pulls = listOf(pr.copy(headSha = "new")))
        assertSame(pushed, refreshedWorkspaceLists(expected, pushed, expected.pulls, expected.stacks, passed))
    }

    @Test fun `inbox poll racing another tab's update merges instead of discarding fresh rows`() {
        val state = DemoData.state(Path.of("/tmp/demo"))
        val (first, second) = state.pulls.take(2)
        val expected = state
        val created = first.copy(number = 9999, title = "Just created")
        val tabUpdated = first.copy(checksStatus = "FAILURE")
        val current = expected.copy(message = "Opened PR", pulls = listOf(created) + expected.pulls.map {
            if (it.number == first.number) tabUpdated else it
        })
        val fetched = expected.pulls.map { if (it.number == second.number) it.copy(checksStatus = "SUCCESS") else it }
        val result = refreshedWorkspaceLists(expected, current, fetched, expected.stacks)
        assertEquals(created, result.pulls.first())
        assertEquals(tabUpdated, result.pulls.single { it.number == first.number })
        assertEquals("SUCCESS", result.pulls.single { it.number == second.number }.checksStatus)
        val removed = current.copy(pulls = current.pulls.filterNot { it.number == second.number })
        assertTrue(refreshedWorkspaceLists(expected, removed, fetched, expected.stacks).pulls.none { it.number == second.number })
    }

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
            assertEquals(60_000, timer.delayMillis)
            assertFalse(timer.running)
            timer.tick(); assertEquals(0, refreshed)
            visible = true; timer.updateVisibility(); assertTrue(timer.running)
            assertEquals(1, refreshed)
            timer.tick(); assertEquals(2, refreshed)
            eligible = false; timer.tick(); assertEquals(2, refreshed)
            eligible = true; visible = false; timer.updateVisibility()
            assertFalse(timer.running); assertTrue(cancelled > 0)
            timer.tick(); assertEquals(2, refreshed)
            visible = true; timer.updateVisibility(); assertEquals(3, refreshed)
            timer.dispose(); assertFalse(timer.running)
            assertEquals(previousListeners, surface.hierarchyListeners.size)
            timer.updateVisibility(); timer.tick(); assertEquals(3, refreshed)
        }
    }

    @Test fun `refresh menu selects a single interval and applies it to the visible timer`() {
        SwingUtilities.invokeAndWait {
            var saved = 60
            val schedule = RefreshSchedule(saved) { saved = it }
            val timer = VisibleWorkspaceRefresh(emptyList(), { true }, {}, {}, { true }, schedule = schedule)
            fun checkMenu(menu: List<RefreshIntervalAction>, expected: RefreshInterval) {
                assertEquals(expected, menu.single { it.selected() }.interval)
            }
            checkMenu(refreshIntervalActions(schedule), RefreshInterval.MINUTE)
            try {
                for (interval in RefreshInterval.entries + RefreshInterval.TWO_MINUTES) {
                    refreshIntervalActions(schedule)[interval.ordinal].choose()
                    assertEquals(interval.seconds, saved)
                    assertEquals(interval != RefreshInterval.OFF, timer.running)
                    assertEquals(saved * 1000, timer.delayMillis)
                    checkMenu(refreshIntervalActions(schedule), interval)
                    checkMenu(refreshIntervalActions(RefreshSchedule(saved)), interval)
                }
            } finally {
                timer.dispose()
            }
        }
    }

    @Test fun `changing interval reschedules active and future tabs without refreshing hidden tabs`() {
        SwingUtilities.invokeAndWait {
            val saved = mutableListOf<Int>()
            val schedule = RefreshSchedule(-1) { saved.add(it) }
            assertEquals(RefreshInterval.MINUTE, schedule.interval)
            var polls = 0
            var shown = 0
            var cancelled = 0
            var visible = true
            val active = VisibleWorkspaceRefresh(emptyList(), { true }, { polls++ }, { cancelled++ },
                { visible }, { shown++ }, schedule)
            val hidden = VisibleWorkspaceRefresh(emptyList(), { true }, { fail("hidden refresh") }, {},
                { false }, schedule = schedule)
            schedule.interval = RefreshInterval.HALF_MINUTE
            assertEquals(30_000, active.delayMillis)
            assertTrue(active.running)
            assertFalse(hidden.running)
            assertEquals(1, polls)
            schedule.interval = RefreshInterval.OFF
            assertFalse(active.running)
            assertEquals(1, cancelled)
            visible = false
            active.updateVisibility()
            visible = true
            active.updateVisibility()
            active.updateVisibility()
            active.tick()
            assertEquals(2, shown)
            assertEquals(1, polls)
            assertFalse(active.running)
            assertEquals(RefreshInterval.OFF, RefreshSchedule(saved.last()).interval)
            schedule.interval = RefreshInterval.FIVE_MINUTES
            assertTrue(active.running)
            assertEquals(300_000, active.delayMillis)
            active.tick()
            assertEquals(2, polls)
            active.dispose()
            hidden.dispose()
            schedule.interval = RefreshInterval.TWO_MINUTES
            assertFalse(active.running)
            assertEquals(listOf(30, 0, 300, 120), saved)
            val newTab = VisibleWorkspaceRefresh(emptyList(), { true }, {}, {}, { true }, schedule = schedule)
            assertEquals(120_000, newTab.delayMillis)
            newTab.dispose()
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

    @Test fun `visible review picks up completed checks and pushed files without losing navigation`() {
        val state = DemoData.state(Path.of("/tmp/demo"))
        val old = DemoData.snapshot(state.pulls.first()).copy(checks = listOf(CheckResult("CI", "queued", "", "")))
        val before = state.copy(snapshot = old, reviewDetails = true)
        val path = old.files.first().path
        val current = before.copy(selectedDiffPath = path)
        val passed = old.copy(checks = listOf(CheckResult("CI", "completed", "success", "")))
        val checked = refreshedWorkspaceLists(before, current, before.pulls, before.stacks, passed)
        assertEquals("All reported checks passed", checkStatusText(checked.snapshot!!.checks))
        assertEquals(path, checked.selectedDiffPath)
        val pushed = passed.copy(pr = passed.pr.copy(headSha = "new"),
            files = passed.files + passed.files.first().copy(path = "new.txt"))
        val updated = refreshedWorkspaceLists(checked, checked, checked.pulls, checked.stacks, pushed)
        assertEquals(pushed, updated.snapshot)
        assertEquals(path, updated.selectedDiffPath)
        assertSame(updated, refreshedWorkspaceLists(checked, updated, emptyList(), emptyList(), passed))
    }

    @Test fun `visible stack picks up layer check results`() {
        val state = DemoData.state(Path.of("/tmp/demo"))
        val stack = state.stacks.first()
        val before = state.copy(stack = stack)
        val details = StackDetails(stack, stack.layers.map { StackLayerDetails(it, checks = "SUCCESS") }, state.branch)
        val after = refreshedWorkspaceLists(before, before, state.pulls, state.stacks, details = details)
        assertEquals(details, after.stackDetails)
        val local = details.copy(warning = "GitHub unavailable", layers = details.layers.map {
            it.copy(checks = "", repairReason = "Missing recorded base")
        })
        val broken = refreshedWorkspaceLists(after, after, state.pulls, state.stacks, details = local)
        assertTrue(broken.stackDetails!!.needsRepair)
        assertEquals("SUCCESS", broken.stackDetails!!.layers.first().checks)
        val repaired = refreshedWorkspaceLists(broken, broken, state.pulls, state.stacks, details = details)
        assertFalse(repaired.stackDetails!!.needsRepair)
    }
}
