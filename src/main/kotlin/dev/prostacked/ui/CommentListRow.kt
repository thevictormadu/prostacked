package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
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
        cardFill = if (selected && !muted) list.selectionBackground else ProStackedColors.cardBackground
        cardAccent = accent
        cardOutline = if (selected && !muted) list.selectionBackground else ProStackedColors.cardBorder
        val textColor = if (selected) list.selectionForeground else list.foreground
        excerpt.setMarkdown(body)
        excerpt.font = JBFont.create(list.font, false).asPlain()
        val mutedColor = ProStackedColors.mutedText
        excerpt.foreground = if (muted) mutedColor else textColor
        metadata.icon = avatar
        metadata.text = details
        metadata.font = JBFont.create(list.font, false).asPlain().lessOn(2f)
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
        // Accent cards keep the outline so drafts match published comment cards.
        cardAccent?.let { accent ->
            val clipped = graphics.create() as Graphics2D
            clipped.clip(java.awt.geom.RoundRectangle2D.Float(x.toFloat(), y.toFloat(),
                cardWidth.toFloat(), cardHeight.toFloat(), radius.toFloat(), radius.toFloat()))
            clipped.color = accent
            clipped.fillRect(x, y, JBUI.scale(3), cardHeight)
            clipped.dispose()
        }
        graphics.color = cardOutline
        graphics.drawRoundRect(x, y, cardWidth, cardHeight, radius, radius)
        graphics.dispose()
    }
}

private class CommentStatusBadge(status: String, baseFont: Font, muted: Boolean) : JBLabel(status) {
    private val failure = status in setOf("Publish failed", "Needs recheck") && !muted
    private val fill = if (status == "Resolved" && !muted) ProStackedColors.successBackground
        else if (failure) ProStackedColors.failureBackground else ProStackedColors.neutralBackground
    init {
        isOpaque = false
        font = baseFont
        border = JBUI.Borders.empty(1, 5)
        foreground = if (status == "Resolved" && !muted) ProStackedColors.successForeground
            else if (failure) ProStackedColors.failureForeground else ProStackedColors.neutralForeground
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
