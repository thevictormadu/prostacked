package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*

internal data class StackDisplayRow(val branch: String, val details: StackLayerDetails? = null, val base: Boolean = false,
                                   val head: Boolean = false, val first: Boolean = false, val last: Boolean = false)
internal fun stackDisplayRows(stack: PrStack, details: StackDetails?, current: String): List<StackDisplayRow> =
    stack.layers.asReversed().mapIndexed { index, layer ->
        StackDisplayRow(layer.branch, details?.layers?.firstOrNull { it.layer.branch == layer.branch } ?: StackLayerDetails(layer),
            head = layer.branch == current, first = index == 0)
    } + StackDisplayRow(stack.base, base = true, head = stack.base == current, last = true)

internal class StackLayerRenderer : ListCellRenderer<StackDisplayRow> {
    override fun getListCellRendererComponent(list: JList<out StackDisplayRow>, value: StackDisplayRow, index: Int, selected: Boolean, focus: Boolean): Component {
        val foreground = if (selected) list.selectionForeground else list.foreground
        val detail = value.details
        return JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            isOpaque = true; background = if (selected) list.selectionBackground else list.background
            border = JBUI.Borders.empty(0, 4, 0, 10)
            add(object : JComponent() {
                init { preferredSize = JBUI.size(15, 1) }
                override fun paintComponent(g: Graphics) {
                    val copy = g.create() as Graphics2D
                    copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    val x = JBUI.scale(6); val y = JBUI.scale(8) + list.getFontMetrics(list.font).height / 2
                    copy.color = JBColor(0x94999F, 0x60666D)
                    if (!value.first) copy.drawLine(x, 0, x, y)
                    if (!value.last) copy.drawLine(x, y, x, height)
                    copy.color = if (detail?.layer?.state == "open" && detail.draft == false) JBColor(0x267A43, 0x59B865) else JBColor(0x73767C, 0x9AA0A8)
                    if (value.base) copy.fillRect(x - 4, y - 4, 8, 8)
                    else if (value.head) copy.fillOval(x - 4, y - 4, 8, 8)
                    else { copy.stroke = BasicStroke(2f); copy.drawOval(x - 3, y - 3, 6, 6) }
                    copy.dispose()
                }
            }, BorderLayout.WEST)
            val labels = JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(4))).apply {
                isOpaque = false; border = JBUI.Borders.empty(8, 0, 10, 0)
                add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(JBLabel(value.branch).apply { this.foreground = foreground; font = list.font.deriveFont(Font.BOLD); putClientProperty("html.disable", true) })
                    add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
                        isOpaque = false
                        detail?.layer?.pr?.let { add(JBLabel("#$it").apply { this.foreground = JBColor.GRAY; font = list.font.deriveFont(Font.PLAIN, list.font.size2D - 2) }) }
                        add(PullRequestStateBadge().apply {
                            val state = when { value.base -> "base"; detail?.draft == true -> "draft"; else -> detail?.layer?.state ?: "local" }
                            setState(state, list.font)
                            border = JBUI.Borders.empty(0, 4)
                            if (state == "open" && detail?.draft == false) text = "READY"
                        })
                        if (detail?.needsRebase == true) add(JBLabel("Needs rebase").apply {
                            this.foreground = JBColor(0xA55A16, 0xE5A04F); font = list.font.deriveFont(list.font.size2D - 2)
                        })
                        if (value.head) add(JBLabel("HEAD").apply {
                            this.foreground = JBColor.GRAY
                            font = list.font.deriveFont(Font.PLAIN, list.font.size2D - 3)
                        })
                    }, BorderLayout.EAST)
                })
                if (!value.base) add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                    isOpaque = false
                    add(JBLabel(detail?.layer?.title.orEmpty().ifBlank {
                        if (detail?.layer?.pr == null) "Local branch · no pull request" else "Pull request #${detail.layer.pr}"
                    }).apply {
                        this.foreground = JBColor.GRAY; font = list.font.deriveFont(list.font.size2D - 2)
                        putClientProperty("html.disable", true)
                    })
                    add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
                        isOpaque = false
                        detail?.additions?.let { add(JBLabel("+$it").apply { this.foreground = JBColor(0x267A43, 0x83C795); font = list.font.deriveFont(list.font.size2D - 2) }) }
                        detail?.deletions?.let { add(JBLabel("−$it").apply { this.foreground = JBColor(0xA6474E, 0xDA979C); font = list.font.deriveFont(list.font.size2D - 2) }) }
                        if (detail?.layer?.pr != null) add(StackChecksBadge(detail.checks, list.font))
                    }, BorderLayout.EAST)
                })
            }
            if (!value.base) labels.add(JBLabel(detail?.counts?.text() ?: "File and commit counts unavailable").apply {
                this.foreground = if (selected) list.selectionForeground else JBColor.GRAY
                font = list.font.deriveFont(list.font.size2D - 2)
            })
            add(labels)
            preferredSize = Dimension(0, labels.preferredSize.height)
            toolTipText = value.branch + if (detail?.needsRebase == true) " · Behind its local parent or last-fetched remote base" else ""
        }
    }
}
