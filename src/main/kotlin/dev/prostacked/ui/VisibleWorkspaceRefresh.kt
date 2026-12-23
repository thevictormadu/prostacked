package dev.prostacked.ui

import com.intellij.openapi.Disposable
import dev.prostacked.core.*
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.JComponent
import javax.swing.Timer

/** EDT-owned timer. Only the visible panel polls, and only while automatic refresh is enabled. */
internal class VisibleWorkspaceRefresh(
    surfaces: List<JComponent>,
    private val eligible: () -> Boolean,
    private val refresh: () -> Unit,
    private val cancel: () -> Unit,
    private val visible: () -> Boolean = { surfaces.any { it.isShowing } },
    private val onShown: () -> Unit = {},
    private val schedule: RefreshSchedule = RefreshSchedule(),
) : Disposable {
    private val panels = surfaces.toList()
    private val editors = mutableSetOf<JComponent>()
    internal fun isVisible() = !disposed && (visible() || editors.any { it.isShowing })

    // The editor can remain on Checks when its tool-window tab is hidden.
    fun watchEditor(editor: JComponent): () -> Unit {
        if (disposed) return {}
        editors.add(editor)
        editor.addHierarchyListener(listener)
        updateVisibility()
        return {
            editors.remove(editor)
            editor.removeHierarchyListener(listener)
            updateVisibility()
        }
    }

    private var disposed = false
    private var showing = false
    private val timer = Timer(schedule.interval.seconds * 1000) { tick() }
    private val unsubscribe = schedule.listen {
        timer.stop()
        timer.delay = schedule.interval.seconds * 1000
        timer.initialDelay = timer.delay
        if (schedule.interval == RefreshInterval.OFF) cancel()
        else if (showing && isVisible()) timer.start()
    }
    internal val delayMillis get() = timer.delay
    private val listener = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L)
            javax.swing.SwingUtilities.invokeLater { updateVisibility() }
    }
    internal val running get() = timer.isRunning
    init { panels.forEach { it.addHierarchyListener(listener) }; updateVisibility() }
    internal fun updateVisibility() {
        if (disposed) return
        val next = isVisible()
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
        if (timer.isRunning) refreshNow()
    }
    fun refreshNow() {
        if (isVisible() && eligible()) refresh()
    }
    override fun dispose() {
        disposed = true; unsubscribe(); timer.stop(); cancel()
        (panels + editors).forEach { it.removeHierarchyListener(listener) }
        editors.clear()
    }
}

internal fun ReviewSnapshot.matchesRevision(latest: PullRequest) =
    pr.number == latest.number && pr.head == latest.head && pr.headSha == latest.headSha &&
        pr.base == latest.base && publishedBaseSha == latest.baseSha

// The inbox has list-only metadata such as comment counts. Keep it when the editor polls one PR.
internal fun List<PullRequest>.withReadiness(latest: PullRequest) = map { row ->
    if (row.number != latest.number || row.headSha != latest.headSha || row.baseSha != latest.baseSha ||
        row.base != latest.base || row.state != latest.state || latest.checksStatus.isBlank()) row
    else row.copy(checksStatus = latest.checksStatus, mergeable = latest.mergeable,
        reviewDecision = latest.reviewDecision, onlyOptionalCheckIssues = latest.onlyOptionalCheckIssues)
}

/**
 * Three-way merge of a list read that raced with local edits (another tab's poll, a created PR).
 * Rows nobody touched since the read began take the fetched value; local edits, additions and removals win.
 */
internal fun <T, K> mergeFetched(expected: List<T>, current: List<T>, fetched: List<T>, key: (T) -> K): List<T> {
    val before = expected.associateBy(key)
    val now = current.associateBy(key)
    val fetchedKeys = fetched.mapTo(mutableSetOf(), key)
    val added = current.filter { key(it) !in before && key(it) !in fetchedKeys }
    return added + fetched.mapNotNull { row ->
        val k = key(row)
        val local = now[k]
        when {
            k !in before -> local ?: row
            local == null -> null
            local != before[k] -> local
            else -> row
        }
    }
}

/** Keep navigation changes made during a read, but discard results after a foreground update. */
internal fun refreshedWorkspaceLists(
    expected: WorkspaceState, current: WorkspaceState,
    pulls: List<PullRequest>, stacks: List<PrStack>,
    review: ReviewSnapshot? = null, details: StackDetails? = null,
): WorkspaceState {
    if (current.busy || current.offline) return current
    // A simultaneous inbox poll can replace the shared lists while the editor is reading checks.
    val listsChanged = current.pulls != expected.pulls || current.stacks != expected.stacks
    if (current !== expected && current != expected.copy(selectedDiffPath = current.selectedDiffPath,
            message = current.message, pulls = current.pulls, stacks = current.stacks)) return current
    if (listsChanged && review != null && current.pulls.any {
            it.number == review.pr.number && (it.headSha != review.pr.headSha || it.base != review.pr.base ||
                (review.publishedBaseSha != null && it.baseSha != review.publishedBaseSha))
        }) return current
    var next = if (!listsChanged) current.copy(pulls = pulls, stacks = stacks)
        else current.copy(pulls = mergeFetched(expected.pulls, current.pulls, pulls) { it.number },
            stacks = mergeFetched(expected.stacks, current.stacks, stacks) { WorkspaceTarget.of(it) })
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
