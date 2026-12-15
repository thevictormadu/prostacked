package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.util.ui.JBUI
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.*

/** The menu's armed row follows mouse and keyboard navigation. The check stays on the active provider. */
internal class AiMenuItem(text: String, icon: Icon? = null, private val checked: Boolean = false) :
    JMenuItem(text, icon) {
    private val label = JLabel(text, icon, SwingConstants.LEADING).apply {
        iconTextGap = JBUI.scale(7)
    }

    init {
        if (checked) getAccessibleContext().accessibleDescription = "Selected provider"
    }

    override fun getPreferredSize(): Dimension {
        label.font = font
        val size = label.preferredSize
        return Dimension(size.width + JBUI.scale(52), maxOf(JBUI.scale(28), size.height + JBUI.scale(8)))
    }

    override fun paintComponent(g: Graphics) {
        val highlighted = isEnabled && getModel().isArmed
        if (highlighted) {
            val copy = g.create() as Graphics2D
            try {
                copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                copy.color = UIManager.getColor("List.selectionBackground")
                val inset = JBUI.scale(3)
                val arc = JBUI.scale(8)
                copy.fillRoundRect(inset, 0, width - 2 * inset, height, arc, arc)
            } finally {
                copy.dispose()
            }
        }
        val padding = JBUI.scale(12)
        label.font = font
        label.isEnabled = isEnabled
        label.foreground = if (highlighted) UIManager.getColor("List.selectionForeground") else foreground
        label.setSize(width - JBUI.scale(44), height)
        val content = g.create(padding, 0, label.width, height)
        try {
            label.paint(content)
        } finally {
            content.dispose()
        }
        if (checked) {
            val mark = AllIcons.Actions.Checked
            mark.paintIcon(this, g, width - padding - mark.iconWidth, (height - mark.iconHeight) / 2)
        }
    }
}
