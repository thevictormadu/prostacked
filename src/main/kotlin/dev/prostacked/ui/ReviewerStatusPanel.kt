package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.ReviewSnapshot
import javax.swing.JPanel
import java.awt.BorderLayout

internal class ReviewerStatusPanel(private val openActivity: () -> Unit, private val conflicts: PrConflictActions) : JPanel(VerticalLayout(JBUI.scale(7))) {
    init { isOpaque = false; border = JBUI.Borders.emptyLeft(8) }
    fun update(snapshot: ReviewSnapshot, state: WorkspaceState, demo: Boolean) {
        removeAll()
        val paused = state.pausedConflict
        if (paused != null || (snapshot.pr.state == "open" && snapshot.pr.mergeable in setOf("dirty", "conflicting"))) {
            val available = !state.busy && !demo && state.activeFixThreads.isEmpty()
            add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(JBLabel("Branch has merge conflicts", AllIcons.General.BalloonError, JBLabel.LEADING))
                add(ActionLink("Resolve conflicts…").apply {
                    isEnabled = available && (!state.offline || paused != null)
                    addActionListener { if (paused == null) conflicts.start() else conflicts.openResolver() }
                })
            })
            if (paused != null) {
                val mode = paused.mode.name.lowercase()
                add(row(ActionLink("Continue $mode") { conflicts.resume(false) }.apply { isEnabled = available },
                    ActionLink("Abort $mode…") { conflicts.resume(true) }.apply { isEnabled = available }))
            }
        }
        val statuses = snapshot.reviewerStatuses
        if (statuses == null) {
            add(JBLabel("Reviewer status unavailable").apply {
                foreground = UIUtil.getContextHelpForeground(); font = JBUI.Fonts.smallFont()
            })
        } else statuses.take(4).forEach { reviewer ->
            val label = when (reviewer.state) {
                "APPROVED" -> "approved review"
                "CHANGES_REQUESTED" -> "requested changes"
                "DISMISSED" -> "review dismissed"
                else -> "left comments"
            }
            val statusIcon = when (reviewer.state) {
                "APPROVED" -> AllIcons.General.InspectionsOK
                "CHANGES_REQUESTED" -> AllIcons.General.Warning
                else -> AllIcons.General.Balloon
            }
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(JBLabel(statusIcon), BorderLayout.WEST)
                add(ActionLink("${reviewer.author} $label").apply {
                    icon = githubAvatar(reviewer.author, reviewer.avatarUrl)
                    iconTextGap = JBUI.scale(6)
                    foreground = UIUtil.getLabelForeground()
                    toolTipText = "Open Summary & Activity"
                    addActionListener { openActivity() }
                })
            })
        }
        if (statuses != null && statuses.size > 4) add(ActionLink("View all ${statuses.size} reviewers…").apply {
            addActionListener { openActivity() }
        })
        isVisible = componentCount > 0
        revalidate(); repaint()
    }
}
