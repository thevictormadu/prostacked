package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Container
import java.awt.Color
import java.awt.image.BufferedImage
import javax.swing.*
import kotlin.test.*

class StackLayerRendererTest {
    @Test fun `stack rows render title description and counts in order for selected and unselected layers`() {
        SwingUtilities.invokeAndWait {
            val layer = StackLayer("feature/pricing-with-a-very-long-branch-name-that-will-truncate", 2, "open", "Calculate pricing")
            val details = StackLayerDetails(layer, false, 21, 1, "FAILURE", counts = StackLayerCounts(3, 2))
            val rows = listOf(StackDisplayRow(layer.branch, details, first = true, head = true), StackDisplayRow("main", base = true, last = true))
            val list = SoftSelectionList(DefaultListModel<StackDisplayRow>().apply { addAll(rows) }).apply {
                background = Color.BLACK
                selectionBackground = Color(0, 0, 200)
            }
            val renderer = StackLayerRenderer()
            fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            for (width in listOf(320, 480)) for (selected in listOf(false, true)) rows.forEachIndexed { index, row ->
                val panel = renderer.getListCellRendererComponent(list, row, index, selected, false) as JPanel
                assertEquals(if (selected) Color(0, 0, 80) else Color.BLACK, panel.background)
                panel.setSize(width, panel.preferredSize.height); repeat(3) { layout(panel) }
                val labels = descendants(panel).filterIsInstance<JLabel>()
                assertTrue(labels.any { it.text == row.branch })
                if (!row.base) {
                    assertTrue(labels.none { it.text == "HEAD" })
                    val y = com.intellij.util.ui.JBUI.scale(8) + list.getFontMetrics(list.font).height / 2
                    fun tooltip(x: Int) = panel.getToolTipText(java.awt.event.MouseEvent(
                        panel, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, x, y, 0, false))
                    assertEquals("Currently checked out", tooltip(com.intellij.util.ui.JBUI.scale(10)))
                    assertEquals(panel.toolTipText, tooltip(width / 2))
                    val title = labels.single { it.text == layer.branch }
                    val description = labels.single { it.text == layer.title }
                    val counts = labels.single { it.text == "3 files · 2 commits" }
                    fun bounds(label: JLabel) = SwingUtilities.convertRectangle(label.parent, label.bounds, panel)
                    val number = labels.single { it.text == "#2" }
                    val added = labels.single { it.text == "+21" }
                    val deleted = labels.single { it.text == "−1" }
                    val checks = labels.filterIsInstance<StackChecksBadge>().single()
                    val badge = labels.filterIsInstance<PullRequestStateBadge>().single()
                    assertTrue(bounds(number).maxX < bounds(title).x)
                    assertTrue(bounds(title).width > 0 && bounds(title).maxX < bounds(badge).x)
                    assertTrue(bounds(description).width > 0 && bounds(description).maxX < bounds(checks).x)
                    assertTrue(bounds(counts).maxX < bounds(added).x)
                    assertTrue(bounds(added).maxX < bounds(deleted).x)
                    assertTrue(bounds(checks).maxX <= panel.width)
                    assertTrue(bounds(checks).intersects(
                        java.awt.Rectangle(0, bounds(description).y, panel.width, bounds(description).height)))
                    assertTrue(bounds(checks).maxY < bounds(counts).y)
                    for (stat in listOf(added, deleted)) assertTrue(bounds(stat).intersects(
                        java.awt.Rectangle(0, bounds(counts).y, panel.width, bounds(counts).height)))
                    assertTrue(bounds(title).maxY < bounds(description).y)
                    assertTrue(bounds(description).maxY < bounds(counts).y)
                    assertTrue(bounds(counts).maxY < panel.height)
                }
            }
        }
    }

    @Test fun `action banners leave the corners transparent in both tones`() {
        SwingUtilities.invokeAndWait {
            for (warning in listOf(false, true)) {
                val banner = ActionBanner(warning).apply { setSize(200, 60) }
                val image = BufferedImage(200, 60, BufferedImage.TYPE_INT_ARGB)
                val graphics = image.createGraphics()
                try { banner.paint(graphics) } finally { graphics.dispose() }
                assertEquals(0, image.getRGB(0, 0))
                assertEquals(banner.background.rgb, image.getRGB(100, 30))
            }
        }
    }
}
