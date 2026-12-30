package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.StackRestorePlan
import dev.prostacked.core.PrStack
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JSeparator

internal fun stackRestoreBlocker(state: WorkspaceState, demo: Boolean, stack: PrStack): String? = when {
    demo -> "Restore is unavailable in the demo. Open a Git repository to restore a stack."
    state.repository == null || state.stack != stack -> "Reopen the stack in its repository and try again."
    state.busy -> "Wait for the current operation to finish or cancel it before restoring."
    state.offline -> "Reconnect and refresh the repository so ProStacked can fetch the remote branches."
    hasPausedStackRebase(state) -> "Continue or abort the paused rebase before restoring the stack."
    else -> null
}

internal class StackRestoreDialog(project: Project, private val plan: StackRestorePlan) : DialogWrapper(project) {
    init {
        title = if (plan.update) "Update stack from GitHub" else "Repair stack"
        setOKButtonText(when {
            plan.update -> "Update local layers"
            plan.replay != null -> "Repair locally"
            plan.layers.all { it.local == it.remote } -> "Repair metadata"
            else -> "Restore from remote"
        })
        setCancelButtonText(if (plan.allowed) "Cancel" else "Close")
        init()
        isOKActionEnabled = plan.allowed
    }

    override fun createCenterPanel(): JComponent = standardDialogPanel(JPanel(VerticalLayout(JBUI.scale(10))).apply {
        add(dialogParagraph(if (plan.update)
            "GitHub has different versions of these layers. Your local branches move to them, and commits you haven't pushed are kept on top. Merged layers and ${plan.stack.base} stay unchanged. Nothing is pushed."
        else if (plan.replay != null)
            "Branch history does not match the stack order. Replay each layer on its expected parent, starting from ${plan.remoteName}/${plan.stack.base}. Publishing rewritten commits requires a separate confirmation."
        else "Compare active layers with ${plan.remoteName}. Restoring updates local branches and their recorded bases. Merged layers, ${plan.stack.base} and GitHub stay unchanged."))
        val rows = ReviewPage().apply {
            border = JBUI.Borders.empty(10, 12)
            plan.layers.asReversed().forEachIndexed { index, layer ->
                if (index > 0) add(JSeparator())
                add(JBLabel(layer.name).apply {
                    font = JBFont.label().asBold()
                    toolTipText = layer.name
                    if (layer.blocked) icon = AllIcons.General.Warning
                })
                add(JBLabel(if (plan.replay != null && !plan.update) "Expected parent · " + (plan.layers.getOrNull(plan.layers.indexOf(layer) - 1)?.name ?: plan.stack.base)
                else if (!layer.published) "Local only · ${layer.local.take(10)}"
                else "Local ${layer.local.take(10)}  →  ${plan.remoteName} ${layer.remote.take(10)}").apply {
                    foreground = UIUtil.getContextHelpForeground()
                })
                add(dialogParagraph(layer.status))
            }
        }
        add(JBScrollPane(rows).apply { preferredSize = JBUI.size(540, (plan.layers.size * 92 + 20).coerceAtMost(320)) })
        add(dialogParagraph(when {
            plan.layers.any { it.blocked } -> "${if (plan.update) "Update" else "Repair"} blocked. Resolve the warnings above and reopen the preview."
            !plan.changed -> "The local stack already matches the remote."
            else -> {
                val checkout = if (plan.layers.any { it.name == plan.checkout })
                    "You’ll return to ${plan.checkout} afterwards."
                else "Your current branch ${plan.checkout} will stay checked out and unchanged."
                "$checkout Original branch tips will be saved under\n${plan.backup}/"
            }
        }))
    })
}
