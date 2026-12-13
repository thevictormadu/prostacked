package dev.prostacked.ui

import dev.prostacked.core.*
import java.awt.event.HierarchyEvent
import javax.swing.JComponent
import javax.swing.SwingUtilities

/** Refresh counts when a composer changes its parent order, without occupying the workspace operation slot. */
internal class StackPreviewCounts(owner: JComponent, private val service: WorkspaceService,
    private val original: PrStack? = null, private val updated: (Map<String, StackLayerCounts>) -> Unit) {
    private var generation = 0
    private var cancellation: Cancellation? = null
    private var shown = false
    init {
        owner.addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) {
                if (owner.isShowing) shown = true
                else if (shown) { generation++; cancellation?.cancel() }
            }
        }
    }
    fun request(base: String, branches: List<String>) {
        cancellation?.cancel()
        val token = Cancellation(); cancellation = token
        val revision = ++generation
        val repo = service.state.repository ?: return
        val cached = service.state.stackDetails?.takeIf { it.stack == original }?.layers.orEmpty().mapNotNull { d -> d.counts?.let { d.layer.branch to it } }.toMap()
        if (service.demo) { updated(cached); return }
        Thread({
            val result = runCatching {
                val git = service.git(repo)
                val local = git.branches().toSet()
                val remote = if (original != null && original.layers.any { it.branch !in local } && !service.state.offline && !service.demo)
                    StackDetailsLoader(repo, service.runner, token).load(original).layers.mapNotNull { d -> d.counts?.let { d.layer.branch to it } }.toMap() else cached
                var parent = base
                var parentRef = base.takeIf { it in local }
                buildMap {
                    branches.forEach { branch ->
                        token.check()
                        if (branch !in local && original?.layers?.none { it.branch == branch } != false) {
                            put(branch, StackLayerCounts(0, 0))
                        } else if (branch in local && parentRef != null) {
                            runCatching { git.layerCounts("refs/heads/$parentRef", "refs/heads/$branch", token) }.getOrNull()?.let { put(branch, it) }
                            parentRef = branch
                        } else {
                            val i = original?.layers?.indexOfFirst { it.branch == branch } ?: -1
                            val originalParent = if (i == 0) original?.base else original?.layers?.getOrNull(i - 1)?.branch
                            if (originalParent == parent) remote[branch]?.let { put(branch, it) }
                            parentRef = branch.takeIf { it in local }
                        }
                        parent = branch
                    }
                }
            }
            SwingUtilities.invokeLater { if (revision == generation) updated(result.getOrDefault(emptyMap())) }
        }, "ProStacked layer counts").apply { isDaemon = true; start() }
    }
}
