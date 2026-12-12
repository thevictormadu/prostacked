package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import java.awt.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.swing.*

/** A fixed trailing column keeps status and discussion count visible even for long titles. */
internal class PullRequestCellRenderer : JPanel(BorderLayout(0, JBUI.scale(3))), ListCellRenderer<PullRequest> {
    private val title = JBLabel().apply { putClientProperty("html.disable", true) }
    private val metadata = JBLabel().apply { putClientProperty("html.disable", true) }
    private val badge = StateBadge()
    private val comments = JBLabel().apply { icon = AllIcons.General.Balloon; iconTextGap = JBUI.scale(4) }
    private val top = JPanel(BorderLayout(JBUI.scale(10), 0)).apply { isOpaque = false }
    private val trailing = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(7), 0)).apply { isOpaque = false }
    init {
        border = JBUI.Borders.empty(7, 8)
        trailing.add(badge); trailing.add(comments)
        top.add(title); top.add(trailing, BorderLayout.EAST)
        add(top, BorderLayout.NORTH); add(metadata, BorderLayout.SOUTH)
    }
    override fun getListCellRendererComponent(list: JList<out PullRequest>, pr: PullRequest, index: Int, selected: Boolean, focus: Boolean): Component {
        background = if (selected) list.selectionBackground else list.background
        val foreground = if (selected) list.selectionForeground else list.foreground
        title.font = list.font.deriveFont(Font.PLAIN)
        title.foreground = foreground
        title.text = pr.title
        val date = pr.createdAt?.takeIf(String::isNotBlank)?.let {
            runCatching { LocalDate.parse(it.take(10)).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)) }.getOrNull()
        }
        metadata.text = "#${pr.number} · ${date?.let { "created $it, " }.orEmpty()}by ${pr.author}"
        metadata.font = list.font.deriveFont(list.font.size2D - 1)
        metadata.foreground = if (selected) foreground else JBColor.namedColor("Label.infoForeground", JBColor(0x73767C, 0x8B8D98))
        comments.font = list.font.deriveFont(list.font.size2D - 1)
        comments.foreground = foreground
        comments.text = pr.commentCount?.toString() ?: "—"
        comments.toolTipText = pr.commentCount?.let { "$it comments" } ?: "Comment count unavailable"
        badge.setState(if (pr.state == "open" && pr.draft) "draft" else pr.state, list.font)
        val count = pr.commentCount?.let { "$it comments" } ?: "comment count unavailable"
        // In a JPanel subclass, Kotlin's property resolves to the nullable protected field.
        // Call the getter explicitly so Swing creates the accessibility context on first paint.
        getAccessibleContext().accessibleName = "${pr.title}, ${metadata.text}, ${badge.text}, $count"
        toolTipText = "${pr.title} · ${pr.head} → ${pr.base} · $count"
        return this
    }
}

private class StateBadge : JLabel() {
    private var fill: Color = Color.GRAY
    init { border = JBUI.Borders.empty(1, 5); isOpaque = false }
    fun setState(state: String, baseFont: Font) {
        text = state.uppercase()
        font = baseFont.deriveFont(Font.PLAIN, baseFont.size2D - 3)
        val colors = when (state) {
            "open" -> JBColor(0xE6F4EA, 0x253A2D) to JBColor(0x267A43, 0x83C795)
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
