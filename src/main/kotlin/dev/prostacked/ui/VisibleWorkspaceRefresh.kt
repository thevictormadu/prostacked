package dev.prostacked.ui

import com.intellij.openapi.Disposable
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.JComponent
import javax.swing.Timer

/** EDT-owned timer. Reopening the panel starts a fresh minute; hidden panels never poll. */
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
        if (visible()) { if (!timer.isRunning) { timer.start(); onShown() } }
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

/** A delayed response must never replace state changed by a foreground operation or another project. */
internal fun refreshedWorkspaceLists(
    expected: WorkspaceState, current: WorkspaceState,
    pulls: List<dev.prostacked.core.PullRequest>, stacks: List<dev.prostacked.core.PrStack>,
): WorkspaceState = if (current !== expected || current.busy || current.offline) current
else current.copy(pulls = pulls, stacks = stacks)
