package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.*
import javax.swing.JLabel

/** Compact status pill; an absent rollup remains unknown rather than implying success. */
internal class StackChecksBadge(status: String, baseFont: Font) : JLabel() {
    private val fill: Color
    init {
        val (symbol, description, colors) = when (status.uppercase()) {
            "SUCCESS" -> Triple("✓", "Checks passed", JBColor(0xE6F4EA, 0x253A2D) to JBColor(0x267A43, 0x83C795))
            "FAILURE", "ERROR" -> Triple("×", "Checks failed", JBColor(0xFBEAEA, 0x442F32) to JBColor(0xA6474E, 0xDA979C))
            "PENDING", "EXPECTED" -> Triple("◷", "Checks pending", JBColor(0xFFF3D6, 0x433821) to JBColor(0x8A5A12, 0xE5BA73))
            else -> Triple("—", "Checks unavailable or not configured", JBColor(0xECEDEF, 0x36383D) to JBColor(0x6C7078, 0xA5A7AE))
        }
        text = "$symbol Checks"; toolTipText = description; getAccessibleContext().accessibleName = description
        font = baseFont.deriveFont(Font.PLAIN, baseFont.size2D - 2)
        fill = colors.first; foreground = colors.second
        border = JBUI.Borders.empty(1, 6); isOpaque = false
    }
    override fun paintComponent(g: Graphics) {
        val copy = g.create() as Graphics2D
        copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        copy.color = fill
        copy.fillRoundRect(0, 0, width, height, height, height)
        copy.color = Color(foreground.red, foreground.green, foreground.blue, 110)
        copy.stroke = BasicStroke(JBUI.scale(1).toFloat())
        copy.drawRoundRect(0, 0, width - 1, height - 1, height - 1, height - 1)
        copy.dispose()
        super.paintComponent(g)
    }
}
