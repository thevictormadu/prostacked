package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import javax.swing.Icon

/** Shared sparkle and lifecycle for AI actions embedded in comment cards, styled as a native link. */
internal class AiActionButton(caption: String, sparkle: Icon, private val running: Boolean, action: () -> Unit) : ActionLink(caption) {
    private val animation = AiReviewAnimation(sparkle) { repaint() }
    init {
        autoHideOnDisable = false
        icon = animation.icon
        if (running) disabledIcon = animation.icon
        addActionListener { action() }
    }
    override fun addNotify() { super.addNotify(); animation.update(running) }
    override fun removeNotify() { animation.update(false); super.removeNotify() }
}
