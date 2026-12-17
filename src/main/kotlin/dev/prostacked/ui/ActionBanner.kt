package dev.prostacked.ui

import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.JPanel

/** Shared surface for contextual guidance and its actions. */
internal class ActionBanner(warning: Boolean = false) : JPanel(BorderLayout(0, JBUI.scale(6))) {
    init {
        isOpaque = false
        background = if (warning) ProStackedColors.bannerWarningBackground else ProStackedColors.bannerInfoBackground
        border = JBUI.Borders.empty(10)
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val canvas = g.create() as Graphics2D
        try {
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            canvas.color = background
            val arc = JBUI.scale(12)
            canvas.fillRoundRect(0, 0, width, height, arc, arc)
        } finally {
            canvas.dispose()
        }
    }
}
