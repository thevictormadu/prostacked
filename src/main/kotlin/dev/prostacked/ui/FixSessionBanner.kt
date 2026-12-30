package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.AiProvider
import java.awt.BorderLayout
import javax.swing.AbstractButton
import javax.swing.JPanel

/** An AI fix as shown beside its review comment. [status] is the result once the session has ended. */
internal data class FixBannerState(val provider: AiProvider? = null, val waiting: Boolean = false, val status: String? = null,
                                   val outcome: String? = null, val terminal: Boolean = false, val summary: Boolean = false)

internal class FixSessionBanner(openTerminal: () -> Unit, viewSummary: () -> Unit) : JPanel(BorderLayout(JBUI.scale(8), 0)) {
    private val label = JBLabel().apply { putClientProperty("html.disable", true); minimumSize = JBUI.size(0, 0) }
    private val terminalLink = ActionLink("Open terminal") { openTerminal() }.apply { autoHideOnDisable = false }
    private val terminalButton = button("Open terminal") { openTerminal() }.apply { isOpaque = false }
    private val summaryLink = ActionLink("View fix summary") { viewSummary() }.apply { autoHideOnDisable = false }

    val bannerHeight get() = if (isVisible) preferredSize.height else 0

    init {
        border = JBUI.Borders.empty(6, 10)
        add(label, BorderLayout.CENTER)
        add(row(summaryLink, terminalLink, terminalButton).apply { isOpaque = false }, BorderLayout.EAST)
        update(FixBannerState())
    }

    /** Updates in place, so a reply being written on the same card keeps its focus. */
    fun update(state: FixBannerState) {
        val name = state.provider?.label
        val attention = name != null && state.waiting
        label.text = when {
            attention -> "Action needed: $name may be waiting for you"
            name != null -> "$name is fixing this in the terminal"
            else -> state.status.orEmpty()
        }
        label.toolTipText = label.text.ifEmpty { null }
        label.icon = when {
            name != null && !state.waiting -> AnimatedIcon.Default.INSTANCE
            attention -> AiProviderBranding.icon(state.provider!!) // A yellow warning sign would vanish on amber.
            state.outcome == "completed" -> AllIcons.General.InspectionsOK
            state.outcome == "failed" -> AllIcons.General.Error
            else -> AllIcons.General.Information
        }
        background = when {
            attention -> ProStackedColors.actionNeededBackground
            name != null -> ProStackedColors.neutralBackground
            state.outcome == "completed" -> ProStackedColors.successBackground
            state.outcome == "failed" -> ProStackedColors.failureBackground
            else -> ProStackedColors.neutralBackground
        }
        label.font = JBFont.label().let { if (attention) it.asBold() else it }
        label.foreground = if (attention) ProStackedColors.actionNeededForeground else com.intellij.util.ui.UIUtil.getLabelForeground()
        border = if (attention) JBUI.Borders.empty(10, 12) else JBUI.Borders.empty(6, 10)
        fun show(action: AbstractButton, shown: Boolean) { action.isVisible = shown; action.isEnabled = shown }
        show(terminalButton, attention && state.terminal)
        show(terminalLink, !attention && state.terminal)
        show(summaryLink, name == null && state.summary)
        isVisible = label.text.isNotEmpty()
        revalidate(); repaint()
    }
}
