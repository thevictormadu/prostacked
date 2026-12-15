package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.JList
import javax.swing.JPanel

/** Shared two-line hierarchy for published comments and private drafts. */
internal class CommentListRow : JPanel(BorderLayout(0, JBUI.scale(4))) {
    private var cardFill: Color = JBColor.PanelBackground
    private var cardAccent: Color? = null
    private var cardOutline: Color = JBColor.border()
    private val excerpt = MarkdownExcerptLabel()
    private val metadata = JBLabel().apply { putClientProperty("html.disable", true) }
    private val badges = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply { isOpaque = false }
    init {
        isOpaque = false
        border = JBUI.Borders.empty(12, 18)
        add(excerpt, BorderLayout.NORTH)
        add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(metadata)
            add(badges, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
    }
    fun update(list: JList<*>, body: String, details: String, selected: Boolean, statuses: List<String> = emptyList(), muted: Boolean = false, accent: Color? = null, avatar: javax.swing.Icon? = null) {
        background = list.background
        cardFill = if (selected && !muted) list.selectionBackground else JBColor(0xF7F8FA, 0x222427)
        cardAccent = accent
        cardOutline = if (selected && !muted) list.selectionBackground else JBColor(0xDFE1E5, 0x393B40)
        val textColor = if (selected) list.selectionForeground else list.foreground
        excerpt.setMarkdown(body)
        excerpt.font = list.font.deriveFont(Font.PLAIN)
        val mutedColor = JBColor.namedColor("Label.infoForeground", JBColor(0x73767C, 0x8B8D98))
        excerpt.foreground = if (muted) mutedColor else textColor
        metadata.icon = avatar
        metadata.text = details
        metadata.font = list.font.deriveFont(Font.PLAIN, (list.font.size2D - 2).coerceAtLeast(10f))
        metadata.foreground = if (selected && !muted) textColor else mutedColor
        badges.removeAll()
        statuses.forEach { status -> badges.add(CommentStatusBadge(status, metadata.font, muted)) }
        badges.isVisible = statuses.isNotEmpty()
        val statusDescription = statuses.joinToString(", ")
        toolTipText = if (muted) "Outdated comment · This location is no longer available; navigation is disabled."
            else null
        getAccessibleContext().accessibleName = "${excerpt.text}, $details, $statusDescription" +
            if (muted) ", navigation unavailable" else ""
    }
    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val graphics = g.create() as Graphics2D
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.color = background
        graphics.fillRect(0, 0, width, height)
        val x = JBUI.scale(8)
        val y = JBUI.scale(4)
        val cardWidth = (width - 2 * x - 1).coerceAtLeast(0)
        val cardHeight = (height - 2 * y - 1).coerceAtLeast(0)
        val radius = JBUI.scale(10)
        graphics.color = cardFill
        graphics.fillRoundRect(x, y, cardWidth, cardHeight, radius, radius)
        val accent = cardAccent
        if (accent == null) {
            graphics.color = cardOutline
            graphics.drawRoundRect(x, y, cardWidth, cardHeight, radius, radius)
        } else {
            graphics.clip(java.awt.geom.RoundRectangle2D.Float(x.toFloat(), y.toFloat(),
                cardWidth.toFloat(), cardHeight.toFloat(), radius.toFloat(), radius.toFloat()))
            graphics.color = accent
            graphics.fillRect(x, y, JBUI.scale(3), cardHeight)
        }
        graphics.dispose()
    }
}

private class CommentStatusBadge(status: String, baseFont: Font, muted: Boolean) : JBLabel(status) {
    private val fill = if (status == "Resolved" && !muted) JBColor(0xE6F4EA, 0x253A2D) else JBColor(0xECEDEF, 0x36383D)
    init {
        isOpaque = false
        font = baseFont
        border = JBUI.Borders.empty(1, 5)
        foreground = if (status == "Resolved" && !muted) JBColor(0x267A43, 0x83C795) else JBColor(0x6C7078, 0xA5A7AE)
    }
    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.color = fill
        graphics.fillRoundRect(0, 0, width, height, JBUI.scale(6), JBUI.scale(6))
        graphics.dispose()
        super.paintComponent(g)
    }
}
