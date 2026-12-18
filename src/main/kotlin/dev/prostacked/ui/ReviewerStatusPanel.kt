package dev.prostacked.ui

import dev.prostacked.core.hasConflicts
import com.intellij.icons.AllIcons
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.ReviewSnapshot
import javax.swing.JPanel
import java.awt.BorderLayout
import java.awt.FlowLayout
import com.intellij.util.ui.WrapLayout

internal fun dev.prostacked.core.PullRequest.approvalNote(): String? =
    if (state == "open" && !draft && reviewDecision == "REVIEW_REQUIRED") "Approval required before merging" else null

internal class ReviewerStatusPanel(private val openActivity: () -> Unit, private val conflicts: PrConflictActions) : JPanel(VerticalLayout(JBUI.scale(6))) {
    init { isOpaque = false }
    fun update(snapshot: ReviewSnapshot, state: WorkspaceState, demo: Boolean) {
        removeAll()
        val paused = state.pausedConflict
        if (paused != null || snapshot.pr.hasConflicts) {
            val available = !state.busy && !demo && state.activeFixThreads.isEmpty()
            val banner = MergeConflictBanner {
                if (paused == null) conflicts.start() else conflicts.openResolver()
            }
            banner.update(if (paused != null) "Conflict resolution paused" else "Merge conflicts with ${snapshot.pr.base}",
                snapshot.pr.url.takeUnless { demo }, available && (!state.offline || paused != null))
            add(banner.panel)
            if (paused != null) {
                val mode = paused.mode.name.lowercase()
                add(row(ActionLink("Continue $mode") { conflicts.resume(false) }.apply { isEnabled = available },
                    ActionLink("Abort $mode…") { conflicts.resume(true) }.apply { isEnabled = available }))
            }
        }
        snapshot.pr.approvalNote()?.let { note ->
            add(JBLabel(note, MergeIndicator.WAITING, JBLabel.LEADING).apply {
                toolTipText = "GitHub requires an approving review before this pull request can be merged"
            })
        }
        // Unknown reviewer status adds nothing actionable, so the row is simply omitted.
        val statuses = snapshot.reviewerStatuses.orEmpty()
        if (statuses.isNotEmpty()) add(JPanel(WrapLayout(FlowLayout.LEFT, JBUI.scale(10), JBUI.scale(2))).apply {
            isOpaque = false
            statuses.take(4).forEach { reviewer -> add(reviewerChip(reviewer.author, reviewer.avatarUrl, reviewer.state)) }
            if (statuses.size > 4) add(ActionLink("+${statuses.size - 4} more").apply {
                toolTipText = "View all ${statuses.size} reviewers"; addActionListener { openActivity() }
            })
        })
        isVisible = componentCount > 0
        revalidate(); repaint()
    }

    private fun reviewerChip(author: String, avatarUrl: String?, state: String) = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
        isOpaque = false
        val label = when (state) {
            "APPROVED" -> "approved"
            "CHANGES_REQUESTED" -> "requested changes"
            "DISMISSED" -> "review dismissed"
            else -> "left comments"
        }
        add(JBLabel(when (state) {
            "APPROVED" -> AllIcons.General.InspectionsOK
            "CHANGES_REQUESTED" -> AllIcons.General.Warning
            else -> AllIcons.General.Balloon
        }), BorderLayout.WEST)
        add(ActionLink(author).apply {
            icon = githubAvatar(author, avatarUrl); iconTextGap = JBUI.scale(4)
            foreground = UIUtil.getLabelForeground()
            toolTipText = "$author $label · Open Summary & Activity"
            accessibleContext.accessibleName = "$author $label"
            addActionListener { openActivity() }
        })
    }
}
