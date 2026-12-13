package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Container
import javax.swing.*
import kotlin.test.*

class StackLayerRendererTest {
    @Test fun `stack rows render title description and counts in order for selected and unselected layers`() {
        SwingUtilities.invokeAndWait {
            val layer = StackLayer("feature/pricing", 2, "open", "Calculate pricing")
            val details = StackLayerDetails(layer, false, 21, 1, "FAILURE", counts = StackLayerCounts(3, 2))
            val rows = listOf(StackDisplayRow(layer.branch, details, first = true), StackDisplayRow("main", base = true, last = true))
            val list = JList(rows.toTypedArray())
            val renderer = StackLayerRenderer()
            fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            for (selected in listOf(false, true)) rows.forEachIndexed { index, row ->
                val panel = renderer.getListCellRendererComponent(list, row, index, selected, false) as JPanel
                panel.setSize(480, panel.preferredSize.height); repeat(3) { layout(panel) }
                val labels = descendants(panel).filterIsInstance<JLabel>()
                assertTrue(labels.any { it.text == row.branch })
                if (!row.base) {
                    val title = labels.single { it.text == layer.branch }
                    val description = labels.single { it.text == layer.title }
                    val counts = labels.single { it.text == "3 files changed · 2 commits" }
                    fun bounds(label: JLabel) = SwingUtilities.convertRectangle(label.parent, label.bounds, panel)
                    assertTrue(bounds(title).maxY < bounds(description).y)
                    assertTrue(bounds(description).maxY < bounds(counts).y)
                    assertTrue(bounds(counts).maxY < panel.height)
                }
            }
        }
    }
}
