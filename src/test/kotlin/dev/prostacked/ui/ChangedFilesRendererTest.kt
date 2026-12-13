package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.tree.DefaultMutableTreeNode
import kotlin.test.*

class ChangedFilesRendererTest {
    @Test fun `compact indicators remain vertically centered in tall rows`() {
        SwingUtilities.invokeAndWait {
            val renderer = ChangedFilesRenderer { com.intellij.icons.AllIcons.FileTypes.Any_type }
            val tree = JTree().apply { font = Font(Font.DIALOG, Font.PLAIN, 16) }
            val file = dev.prostacked.core.ChangedFile("file.java", null, "modified", 104, 29, null)
            renderer.viewed = mapOf(file.path to true)
            renderer.comments = mapOf(file.path to FileCommentIndicators(1, 1, 2))
            val node = DefaultMutableTreeNode(FileTreeEntry(file.path, file.path, file))
            renderer.getTreeCellRendererComponent(tree, node, true, false, true, 0, false)
            val indicators = renderer.components.last() as javax.swing.JPanel
            for (height in listOf(24, 36, 48)) {
                renderer.setSize(600, height); renderer.doLayout(); indicators.doLayout()
                indicators.components.filter { it.isVisible }.forEach { label ->
                    assertTrue(kotlin.math.abs(label.y + label.height / 2.0 - indicators.height / 2.0) <= 1)
                }
            }
            indicators.components.filterIsInstance<javax.swing.JLabel>().filter { !it.text.isNullOrBlank() }.forEach {
                assertTrue(it.font.size2D < tree.font.size2D)
            }
            assertEquals(com.intellij.util.ui.JBUI.scale(12), DraftCommentIcons.ai.iconWidth)
        }
    }
    @Test fun `indicator hover targets have individual tooltips and counts keep a right inset`() {
        SwingUtilities.invokeAndWait {
            val renderer = ChangedFilesRenderer { com.intellij.icons.AllIcons.FileTypes.Any_type }
            val tree = JTree().apply { font = Font(Font.DIALOG, Font.PLAIN, 13) }
            val file = dev.prostacked.core.ChangedFile("src/file.kt", null, "modified", 22, 0, null)
            renderer.viewed = mapOf(file.path to true)
            renderer.comments = mapOf(file.path to FileCommentIndicators(2, 1, 3))
            val node = DefaultMutableTreeNode(FileTreeEntry("file.kt", file.path, file))
            renderer.getTreeCellRendererComponent(tree, node, true, false, true, 0, false)
            renderer.setSize(500, 28)
            renderer.doLayout()
            val counts = renderer.components.last() as javax.swing.JPanel
            counts.doLayout()
            fun point(index: Int) = counts.components[index].let {
                java.awt.Point(counts.x + it.x + it.width / 2, counts.y + it.y + it.height / 2)
            }
            assertEquals("1 unpublished manual draft", renderer.tooltipAt(point(0)))
            assertEquals("1 unpublished AI-generated draft", renderer.tooltipAt(point(1)))
            assertEquals("File marked viewed", renderer.tooltipAt(point(2)))
            assertEquals("3 published comments", renderer.tooltipAt(point(3)))
            assertNull(renderer.tooltipAt(point(4)))
            assertNull(renderer.tooltipAt(point(5)))
            val last = counts.components.last()
            assertTrue(renderer.width - (counts.x + last.x + last.width) >= com.intellij.util.ui.JBUI.scale(20))
        }
    }
    @Test fun `only viewed files show an eye without status text`() {
        SwingUtilities.invokeAndWait {
            val renderer = ChangedFilesRenderer { com.intellij.icons.AllIcons.FileTypes.Any_type }
            val tree = JTree()
            val file = dev.prostacked.core.ChangedFile("a.kt", null, "modified", 1, 0, null)
            val node = DefaultMutableTreeNode(FileTreeEntry(file.path, file.path, file))
            for (state in listOf(true, false, null)) {
                renderer.viewed = mapOf(file.path to state)
                renderer.getTreeCellRendererComponent(tree, node, false, false, true, 0, false)
                val eye = (renderer.components.last() as javax.swing.JPanel).components[2] as javax.swing.JLabel
                assertEquals(state == true, eye.isVisible)
                assertTrue(eye.text.isNullOrEmpty())
                assertNotNull(eye.icon)
            }
        }
    }
    @Test fun `unselected rows preserve dark light and scope backgrounds after selection`() {
        SwingUtilities.invokeAndWait {
            val renderer = ChangedFilesRenderer()
            val tree = JTree().apply { font = Font(Font.DIALOG, Font.PLAIN, 13) }
            val image = BufferedImage(360, 90, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            listOf(Color(0x191A1C), Color(0xFFFFFF), Color(0x302420)).forEachIndexed { index, backdrop ->
                tree.background = backdrop
                tree.foreground = if (index == 1) Color.BLACK else Color(0xDADCE0)
                val node = DefaultMutableTreeNode(FileTreeEntry("src/authentication", "src/authentication"))
                // The renderer is reused: a selected row must not leak its fill into the next row.
                renderer.getTreeCellRendererComponent(tree, node, true, true, false, index, true)
                val cell = renderer.getTreeCellRendererComponent(tree, node, false, true, false, index, false)
                assertEquals("src/authentication", renderer.toolTipText)
                assertNull(cell.background, "Normal rows must let the tree paint its own background")
                cell.setSize(360, 30)
                val rowGraphics = graphics.create(0, index * 30, 360, 30)
                rowGraphics.color = backdrop; rowGraphics.fillRect(0, 0, 360, 30)
                cell.paint(rowGraphics); rowGraphics.dispose()
                assertEquals(backdrop.rgb, image.getRGB(350, index * 30 + 15))
            }
            graphics.dispose()
            val output = Path.of("build/reports/ui/changed-files-backgrounds.png")
            Files.createDirectories(output.parent)
            ImageIO.write(image, "png", output.toFile())
        }
    }
}
