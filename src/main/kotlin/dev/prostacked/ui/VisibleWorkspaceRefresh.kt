package dev.prostacked.ui

import com.intellij.openapi.Disposable
import dev.prostacked.core.*
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.JComponent
import javax.swing.Timer

/** EDT-owned timer. Reopening refreshes immediately and restarts the minute timer; hidden panels never poll. */
internal class VisibleWorkspaceRefresh(
    private val surfaces: List<JComponent>,
    private val eligible: () -> Boolean,
    private val refresh: () -> Unit,
    private val cancel: () -> Unit,
    private val visible: () -> Boolean = { surfaces.any { it.isShowing } },
    private val onShown: () -> Unit = {},
) : Disposable {
    private var disposed = false
    private val timer = Timer(INTERVAL_MS) { tick() }.apply { isCoalesce = true }
    private val listener = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L)
            javax.swing.SwingUtilities.invokeLater { updateVisibility() }
    }
    internal val running get() = timer.isRunning
    init { surfaces.forEach { it.addHierarchyListener(listener) }; updateVisibility() }
    internal fun updateVisibility() {
        if (disposed) return
        if (visible()) { if (!timer.isRunning) { timer.start(); onShown(); tick() } }
        else { timer.stop(); cancel() }
    }
    internal fun tick() {
        if (!disposed && visible() && eligible()) refresh()
    }
    override fun dispose() {
        disposed = true; timer.stop(); cancel()
        surfaces.forEach { it.removeHierarchyListener(listener) }
    }
    companion object { const val INTERVAL_MS = 60_000 }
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
            cached?.copy(needsRebase = fresh.needsRebase, repairReason = fresh.repairReason, counts = fresh.counts ?: cached.counts)
                ?: fresh
        })
        next = next.copy(stack = details.stack, stackDetails = refreshed, stackDetailsError = null,
            stackSelection = current.stackSelection?.takeIf { branch -> details.stack.layers.any { it.branch == branch } })
    }
    return next
}
