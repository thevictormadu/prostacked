package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import java.awt.*
import javax.swing.JLabel
import javax.swing.UIManager

/** Shared by list rows, the changed-files header, and the summary. */
internal class PullRequestStateBadge : JLabel() {
    private var fill: Color = Color.GRAY
    init { border = JBUI.Borders.empty(1, 5); isOpaque = false }
    fun setPullRequest(pr: PullRequest) = setState(
        if (pr.state == "open" && pr.draft) "draft" else pr.state, UIManager.getFont("Label.font"))

    fun setState(state: String, baseFont: Font) {
        text = state.uppercase()
        font = baseFont.deriveFont(Font.PLAIN, baseFont.size2D - 3)
        val colors = when (state) {
            "ready", "open" -> JBColor(0xE6F4EA, 0x253A2D) to JBColor(0x267A43, 0x83C795)
            "not ready", "warning" -> JBColor(0xF7EEDB, 0x423929) to JBColor(0x866626, 0xC7AE77)
            "merged" -> JBColor(0xEEE8F8, 0x373044) to JBColor(0x7655A0, 0xB7A0D4)
            "closed" -> JBColor(0xFBEAEA, 0x442F32) to JBColor(0xA6474E, 0xDA979C)
            else -> JBColor(0xECEDEF, 0x36383D) to JBColor(0x6C7078, 0xA5A7AE)
        }
        fill = colors.first; foreground = colors.second
    }
    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.color = fill
        graphics.fillRoundRect(0, 0, width, height, JBUI.scale(5), JBUI.scale(5))
        graphics.dispose()
        super.paintComponent(g)
    }
}
