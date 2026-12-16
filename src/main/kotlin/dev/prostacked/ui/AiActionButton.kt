package dev.prostacked.ui

import javax.swing.Icon
import javax.swing.JButton

/** Shared sparkle and lifecycle for AI actions embedded in comment cards. */
internal class AiActionButton(caption: String, sparkle: Icon, private val running: Boolean, action: () -> Unit) : JButton(caption) {
    private val animation = AiReviewAnimation(sparkle) { repaint() }
    init {
        isOpaque = false
        putClientProperty("JButton.paintShadow", false)
        cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
        icon = animation.icon
        if (running) disabledIcon = animation.icon
        addActionListener { action() }
    }
    override fun addNotify() { super.addNotify(); animation.update(running) }
    override fun removeNotify() { animation.update(false); super.removeNotify() }
}
