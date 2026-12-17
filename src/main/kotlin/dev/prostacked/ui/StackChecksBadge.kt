package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.util.IconUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.*
import javax.swing.JLabel

/** Compact status pill; an absent rollup remains unknown rather than implying success. */
internal class StackChecksBadge(status: String, baseFont: Font) : JLabel() {
    private val fill: Color
    init {
        val (statusIcon, description, colors) = when (status.uppercase()) {
            "SUCCESS" -> Triple(AllIcons.General.InspectionsOK, "Checks passed", ProStackedColors.successBackground to ProStackedColors.successForeground)
            "FAILURE", "ERROR" -> Triple(AllIcons.General.BalloonError, "Checks failed", ProStackedColors.failureBackground to ProStackedColors.failureForeground)
            "PENDING", "EXPECTED" -> Triple(AllIcons.Vcs.History, "Checks pending", ProStackedColors.warningBackground to ProStackedColors.warningForeground)
            else -> Triple(AllIcons.RunConfigurations.TestUnknown, "Checks unavailable or not configured", ProStackedColors.neutralBackground to ProStackedColors.neutralForeground)
        }
        text = "Checks"; toolTipText = description; getAccessibleContext().accessibleName = description
        font = JBFont.create(baseFont, false).asPlain().lessOn(3f)
        icon = IconUtil.scale(statusIcon, null, 0.75f); iconTextGap = JBUI.scale(3)
        fill = colors.first; foreground = colors.second
        border = JBUI.Borders.empty(0, 4); isOpaque = false
    }
    override fun paintComponent(g: Graphics) {
        val copy = g.create() as Graphics2D
        copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        copy.color = fill
        copy.fillRoundRect(0, 0, width, height, height, height)
        copy.dispose()
        super.paintComponent(g)
    }
}
