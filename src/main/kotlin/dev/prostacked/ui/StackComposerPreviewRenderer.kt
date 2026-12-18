package dev.prostacked.ui

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.*
import javax.swing.*

/** Keep the branch, badge and counts together; separate layers with padding, not stretched text. */
internal class StackComposerPreviewRenderer(
    private val base: () -> String, private val planned: () -> Set<String>, private val local: () -> Set<String>,
    private val counts: () -> Map<String, dev.prostacked.core.StackLayerCounts> = { emptyMap() },
    private val pending: () -> String = { "Counts unavailable" },
) : ListCellRenderer<String> {
    override fun getListCellRendererComponent(list: JList<out String>, value: String, index: Int, selected: Boolean, focus: Boolean): Component {
        val isBase = index == list.model.size - 1
        val highlighted = selected && value in planned()
        val caption = when {
            isBase -> "Base"
            index == 0 -> if (value !in local()) "Top · New" else "Top"
            value !in local() -> "New"
            value !in planned() -> "Existing"
            else -> null
        }
        val header = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(JBLabel(value).apply {
                putClientProperty("html.disable", true)
                foreground = if (highlighted) list.selectionForeground else list.foreground
                font = JBFont.create(list.font, false).let { if (index == 0 && !isBase) it.asBold() else it.asPlain() }
            })
            caption?.let { text ->
                add(JPanel(GridBagLayout()).apply {
                    isOpaque = false
                    add(PullRequestStateBadge().apply { setState(text, list.font); this.text = text })
                }, BorderLayout.EAST)
            }
        }
        val labels = JPanel(VerticalLayout(JBUI.scale(3))).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, 0, 10, 0)
            add(header)
            if (!isBase) add(JBLabel(counts()[value]?.text() ?: pending()).apply {
                foreground = if (highlighted) list.selectionForeground else com.intellij.util.ui.UIUtil.getContextHelpForeground()
                font = JBFont.create(list.font, false).lessOn(2f)
            })
        }
        return JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            background = if (highlighted) list.selectionBackground else list.background
            border = JBUI.Borders.empty(0, 8, 0, 10)
            preferredSize = Dimension(JBUI.scale(240), labels.preferredSize.height)
            add(object : JComponent() {
                init { preferredSize = JBUI.size(20, 1) }
                override fun paintComponent(g: Graphics) {
                    val copy = g.create() as Graphics2D
                    copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    copy.color = ProStackedColors.stackPreviewLine
                    copy.stroke = BasicStroke(JBUI.scale(2).toFloat())
                    val x = width / 2; val y = JBUI.scale(8) + header.preferredSize.height / 2
                    if (index > 0) copy.drawLine(x, 0, x, y)
                    if (!isBase) copy.drawLine(x, y, x, height)
                    val radius = JBUI.scale(4)
                    if (isBase) copy.fillRect(x - radius, y - radius, radius * 2, radius * 2)
                    else copy.fillOval(x - radius, y - radius, radius * 2, radius * 2)
                    copy.dispose()
                }
            }, BorderLayout.WEST)
            add(labels)
            toolTipText = if (isBase) "Base: ${base()}" else "$value${if (value !in planned()) " · existing layer" else ""}"
        }
    }
}
