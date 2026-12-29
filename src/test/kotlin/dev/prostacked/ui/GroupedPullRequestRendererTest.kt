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

class GroupedPullRequestRendererTest {
    @Test fun `stack link targets only the header and members share an indented guide`() {
        SwingUtilities.invokeAndWait {
            val prs = DemoData.state(Path.of("/tmp/demo")).pulls.take(3)
            val group = InboxGroup(PrStack(4, "main", prs.take(2).map { StackLayer(it.head, it.number) }), prs.take(2))
            val list = JList(prs.toTypedArray()).apply {
                font = Font(Font.DIALOG, Font.PLAIN, 13)
                background = Color.WHITE; foreground = Color(0x202124)
                fixedCellWidth = 0
                cellRenderer = GroupedPullRequestRenderer { group.visible.associate { it.number to group } }
                setSize(500, 240)
            }
            val first = list.getCellBounds(0, 0)
            val second = list.getCellBounds(1, 1)
            assertTrue(stackHeaderLinkHit(group, prs[0], Point(stackHeaderLinkX() + 4, 10), first, list.font))
            assertFalse(stackHeaderLinkHit(group, prs[0], Point(12, 10), first, list.font), "The chevron toggles; it is not the link")
            assertFalse(stackHeaderLinkHit(group, prs[0], Point(stackHeaderLinkX() + 4, stackHeaderHeight(list.font) + 10), first, list.font))
            assertFalse(stackHeaderLinkHit(group, prs[1], Point(12, second.y + 10), second, list.font))
            assertFalse(stackHeaderLinkHit(group, prs[0], Point(400, 10), first, list.font))
            fun header(pr: PullRequest, point: Point, bounds: Rectangle, collapsed: Boolean = false) =
                stackHeaderHit(group, pr, point, bounds, list.font, collapsed)
            assertTrue(header(prs[0], Point(12, 10), first), "The chevron belongs to the stack menu")
            assertTrue(header(prs[0], Point(400, 10), first))
            val belowHeader = Point(12, stackHeaderHeight(list.font) + 1)
            assertFalse(header(prs[0], belowHeader, first), "The PR under the header keeps its own menu")
            assertTrue(header(prs[0], belowHeader, first, collapsed = true))
            assertFalse(header(prs[1], Point(12, second.y + 10), second))
            val image = BufferedImage(list.width, list.height, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            graphics.color = list.background; graphics.fillRect(0, 0, image.width, image.height)
            var y = 0
            fun layout(parent: Container) { parent.doLayout(); parent.components.filterIsInstance<Container>().forEach(::layout) }
            prs.forEachIndexed { index, pr ->
                val cell = list.cellRenderer.getListCellRendererComponent(list, pr, index, false, false) as Container
                cell.setSize(list.width, cell.preferredSize.height)
                layout(cell)
                val rowGraphics = graphics.create(0, y, cell.width, cell.height)
                cell.paint(rowGraphics); rowGraphics.dispose()
                y += cell.height
            }
            graphics.dispose()
            val path = Path.of("build/reports/ui/grouped-pull-requests.png")
            Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
        }
    }
}
