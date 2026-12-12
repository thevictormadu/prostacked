package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.*
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class StackPresentationTest {
    private val stack = PrStack(4, "main", listOf(StackLayer("demo/live-catalog", 1, "open", "Add product catalog and passing fixture tests"),
        StackLayer("demo/live-pricing", 2, "open", "Calculate pricing with intentional validation defects"),
        StackLayer("demo/live-checkout", 3, "open", "Add checkout with intentional retry idempotency defect")))
    @Test fun `search matches stack number base branch PR number and title`() {
        for (query in listOf("#4", "MAIN", "pricing", "#3", "idempotency")) assertEquals(listOf(stack), filterStacks(listOf(stack), query))
        assertTrue(filterStacks(listOf(stack), "unrelated").isEmpty())
    }
    @Test fun `top layer comes first and HEAD follows the checked out branch`() {
        val rows = stackDisplayRows(stack, null, "demo/live-pricing")
        assertEquals(listOf("demo/live-checkout", "demo/live-pricing", "demo/live-catalog", "main"), rows.map { it.branch })
        assertEquals("demo/live-pricing", rows.single { it.head }.branch)
        assertTrue(rows.last().base); assertTrue(rows.first().first)
    }
    @Test fun `branch composer prevents base duplicate and occupied branches and retains order`() {
        SwingUtilities.invokeAndWait {
            val panel = StackComposerPanel(listOf("main", "one", "occupied"), "main", setOf("occupied"))
            panel.addChoice("main"); panel.addChoice("occupied"); assertTrue(panel.plan.isEmpty())
            panel.addChoice("one"); panel.addChoice("one"); panel.addChoice("new-branch")
            assertEquals(listOf("one", "new-branch"), panel.plan); assertNull(panel.validationError())
        }
    }
    @Test fun `graph rows retain readable titles stats and badges at sidebar width`() {
        SwingUtilities.invokeAndWait {
            val details = StackDetails(stack, stack.layers.mapIndexed { i, layer -> StackLayerDetails(layer, i < 2, 21 + i * 7, i, "FAILURE", i == 0) }, "demo/live-pricing")
            val rows = stackDisplayRows(stack, details, details.branch)
            val list = JList<StackDisplayRow>().apply {
                font = Font(Font.DIALOG, Font.PLAIN, 13); background = Color(0x1E1F22); foreground = Color(0xDADCE0)
                selectionBackground = Color(0x2D4B76); selectionForeground = Color.WHITE
            }
            val image = BufferedImage(550, 56 * 3 + 30, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            rows.forEachIndexed { i, row ->
                val cell = StackLayerRenderer().getListCellRendererComponent(list, row, i, row.base, false) as JPanel
                cell.setSize(550, if (row.base) 30 else 56); layout(cell)
                val title = labels(cell).single { it.text == row.branch }
                assertTrue(title.width > 100, "Branch name should have readable space")
                if (!row.base) assertTrue(labels(cell).any { it.text == "× Checks" })
                val g = graphics.create(0, i * 56, cell.width, cell.height); cell.paint(g); g.dispose()
            }
            graphics.dispose()
            val output = Path.of("build/reports/ui/stack-layers.png"); Files.createDirectories(output.parent); ImageIO.write(image, "png", output.toFile())
        }
    }
    private fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
    private fun labels(c: Container): List<JLabel> = c.components.flatMap { (if (it is JLabel) listOf(it) else emptyList()) + if (it is Container) labels(it) else emptyList() }
}
