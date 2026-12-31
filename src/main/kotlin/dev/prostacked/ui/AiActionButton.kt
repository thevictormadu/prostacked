package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import java.awt.AlphaComposite
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import javax.swing.Icon

/** Shared sparkle and lifecycle for AI actions embedded in comment cards, styled as a native link. */
internal class AiActionButton(caption: String, sparkle: Icon, private val running: Boolean, action: () -> Unit) : ActionLink(caption) {
    private val animation = AiReviewAnimation(sparkle) { repaint() }
    init {
        autoHideOnDisable = false
        icon = animation.icon
        disabledIcon = if (running) animation.icon else DimmedIcon(sparkle)
        addActionListener { action() }
    }
    override fun addNotify() { super.addNotify(); animation.update(running) }
    override fun removeNotify() { animation.update(false); super.removeNotify() }
}

/** Fades with the disabled caption beside it. */
private class DimmedIcon(private val base: Icon) : Icon by base {
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val copy = g.create() as Graphics2D
        try {
            copy.composite = AlphaComposite.SrcOver.derive(0.35f)
            base.paintIcon(c, copy, x, y)
        } finally { copy.dispose() }
    }
}
