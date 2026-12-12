package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import java.awt.Font
import javax.swing.*

/** An inset prompt, visually separate from the comment it acts on. */
internal class CommentConfirmationPrompt(
    message: String, caption: String, cardBackground: Color,
    cancel: () -> Unit, confirm: () -> Unit,
) : JPanel(BorderLayout(0, JBUI.scale(8))) {
    init {
        val dark = cardBackground.red * 299 + cardBackground.green * 587 + cardBackground.blue * 114 < 128000
        fun mix(amount: Double): Color {
            val target = if (dark) 255 else 0
            fun channel(value: Int) = (value + (target - value) * amount).toInt()
            return Color(channel(cardBackground.red), channel(cardBackground.green), channel(cardBackground.blue))
        }
        val outline = mix(if (dark) 0.30 else 0.28)
        val textColor = if (dark) Color(0xE6E7EB) else Color(0x24262B)
        val destructive = caption == "Delete"
        background = mix(if (dark) 0.065 else 0.035)
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(outline, JBUI.scale(1), true), JBUI.Borders.empty(12))
        val title = if (destructive) "Delete comment?" else "Publish comment?"
        getAccessibleContext().accessibleName = title
        add(JBLabel(title).apply {
            font = font.deriveFont(Font.BOLD)
            foreground = textColor
            icon = if (destructive) AllIcons.General.Warning else AllIcons.General.BalloonInformation
            iconTextGap = JBUI.scale(8)
        }, BorderLayout.NORTH)
        add(JBTextArea(message).apply {
            isEditable = false; isFocusable = false; isOpaque = false
            lineWrap = true; wrapStyleWord = true
            font = UIManager.getFont("Label.font").deriveFont(Font.PLAIN); foreground = textColor
            border = JBUI.Borders.empty()
        })
        add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
            isOpaque = false; border = JBUI.Borders.emptyTop(4)
            // Let the same IDE UI delegate size and paint both buttons, including their borders.
            add(commentCardButton("Cancel", nativeStyle = true).apply { addActionListener { cancel() } })
            add(commentCardButton(caption, primary = !destructive, nativeStyle = true).apply {
                if (destructive) foreground = if (dark) Color(0xFFAAAA) else Color(0xB42318)
                addActionListener { confirm() }
            })
        }, BorderLayout.SOUTH)
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "cancelConfirmation")
        actionMap.put("cancelConfirmation", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) = cancel()
        })
    }
}
