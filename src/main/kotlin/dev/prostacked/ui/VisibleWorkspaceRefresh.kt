package dev.prostacked.ui

import com.intellij.openapi.Disposable
import dev.prostacked.core.*
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.JComponent
import javax.swing.Timer

/** EDT-owned timer. Only the visible panel polls, and only while automatic refresh is enabled. */
internal class VisibleWorkspaceRefresh(
    private val surfaces: List<JComponent>,
    private val eligible: () -> Boolean,
    private val refresh: () -> Unit,
    private val cancel: () -> Unit,
    private val visible: () -> Boolean = { surfaces.any { it.isShowing } },
    private val onShown: () -> Unit = {},
    private val schedule: RefreshSchedule = RefreshSchedule(),
) : Disposable {
    private var disposed = false
    private var showing = false
    private val timer = Timer(schedule.interval.seconds * 1000) { tick() }
    private val unsubscribe = schedule.listen {
        timer.stop()
        timer.delay = schedule.interval.seconds * 1000
        timer.initialDelay = timer.delay
        if (schedule.interval == RefreshInterval.OFF) cancel()
        else if (showing && visible()) timer.start()
    }
    internal val delayMillis get() = timer.delay
    private val listener = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L)
            javax.swing.SwingUtilities.invokeLater { updateVisibility() }
    }
    internal val running get() = timer.isRunning
    init { surfaces.forEach { it.addHierarchyListener(listener) }; updateVisibility() }
    internal fun updateVisibility() {
        if (disposed) return
        val next = visible()
        if (showing == next) return
        showing = next
        if (showing) {
            onShown()
            if (schedule.interval != RefreshInterval.OFF) {
                timer.start()
                tick()
            }
        } else {
            timer.stop()
            cancel()
        }
    }
    internal fun tick() {
        if (!disposed && timer.isRunning && visible() && eligible()) refresh()
    }
    override fun dispose() {
        disposed = true; unsubscribe(); timer.stop(); cancel()
        surfaces.forEach { it.removeHierarchyListener(listener) }
    }
}

/** Keep navigation changes made during a read, but discard results after a foreground update. */
internal fun refreshedWorkspaceLists(
    expected: WorkspaceState, current: WorkspaceState,
    pulls: List<PullRequest>, stacks: List<PrStack>,
    review: ReviewSnapshot? = null, details: StackDetails? = null,
): WorkspaceState {
    if (current.busy || current.offline ||
        (current !== expected && current != expected.copy(selectedDiffPath = current.selectedDiffPath))) return current
    var next = current.copy(pulls = pulls, stacks = stacks)
    val old = current.snapshot
    if (review != null && old != null && old.pr.number == review.pr.number && review != old) {
        val path = DiffFileNavigation(old.files, current.selectedDiffPath)
            .selectionAfterRefresh(review.files, current.selectedDiffPath)
        next = next.copy(snapshot = review, selectedDiffPath = path,
            assessments = if (old.pr.headSha == review.pr.headSha) current.assessments else emptyMap(),
            revision = current.revision + 1)
    }
    if (details != null && current.stack != null && sameStack(current.stack, details.stack)) {
        // A failed GitHub read should neither erase known PR states nor hide local repairs.
        val previous = current.stackDetails?.takeIf { details.warning != null && it.stack == details.stack }
        val refreshed = if (previous == null) details else details.copy(layers = details.layers.map { fresh ->
            val cached = previous.layers.firstOrNull { it.layer.branch == fresh.layer.branch && it.layer.pr == fresh.layer.pr }
            cached?.copy(needsRebase = fresh.needsRebase, effectiveBase = fresh.effectiveBase, repairReason = fresh.repairReason, counts = fresh.counts ?: cached.counts)
                ?: fresh
        })
        next = next.copy(stack = details.stack, branch = details.branch, stackDetails = refreshed, stackDetailsError = null,
            stackSelection = current.stackSelection?.takeIf { branch -> details.stack.layers.any { it.branch == branch } })
    }
    return next
}
