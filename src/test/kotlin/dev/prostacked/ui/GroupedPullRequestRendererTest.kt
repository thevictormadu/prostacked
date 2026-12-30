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
    @Test fun `the checked-out pull request is marked current even inside a collapsed stack`() {
        SwingUtilities.invokeAndWait {
            val demo = DemoData.state(Path.of("/tmp/demo"))
            val prs = demo.pulls.filter { it.state == "open" }.take(3).mapIndexed { i, pr -> pr.copy(head = "branch-$i", headRepository = "acme/app") }
            val state = demo.copy(repository = Repository(Path.of("/tmp/demo"), "acme", "app"), branch = "branch-1", pulls = prs)
            assertEquals(prs[1], currentBranchPull(state))
            assertFalse(prs[1].copy(headRepository = "someone/app").isCheckedOut(state), "A fork's branch with the same name isn't checked out")
            assertFalse(prs[1].copy(state = "merged").isCheckedOut(state))
            fun shown(c: Container): List<Component> = c.components.filter { it.isVisible }.flatMap { listOf(it) + if (it is Container) shown(it) else emptyList() }
            val group = InboxGroup(PrStack(4, "main", prs.take(2).map { StackLayer(it.head, it.number) }), prs.take(2))
            val list = JList(prs.toTypedArray()).apply { font = Font(Font.DIALOG, Font.PLAIN, 13); background = Color.WHITE; foreground = Color(0x202124) }
            fun marked(collapsed: Boolean, groups: Map<Int, InboxGroup>, width: Int = 420) = GroupedPullRequestRenderer(collapsed = { collapsed },
                current = { it.isCheckedOut(state) }) { groups }.let { renderer -> prs.mapIndexed { index, pr ->
                    val cell = renderer.getListCellRendererComponent(list, pr, index, false, false) as Container
                    cell.setSize(width, cell.preferredSize.height)
                    fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
                    layout(cell)
                    shown(cell).filterIsInstance<JLabel>().filter { it.text == "Current" }.onEach { assertTrue(it.width >= it.preferredSize.width) }.size
                } }
            assertEquals(listOf(0, 1, 0), marked(false, emptyMap()))
            val groups = group.visible.associate { it.number to group }
            assertEquals(listOf(0, 1, 0), marked(false, groups, 300))
            assertEquals(1, marked(true, groups).first(), "The heading carries the marker while its rows are hidden")
            val image = BufferedImage(840, 104, BufferedImage.TYPE_INT_RGB); val graphics = image.createGraphics().apply { scale(2.0, 2.0) }
            val cell = PullRequestCellRenderer(current = { true }).getListCellRendererComponent(list, prs[1], 0, false, false) as Container
            cell.setSize(420, 52); fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            layout(cell); cell.paint(graphics); graphics.dispose()
            val path = Path.of("build/reports/ui/inbox-current.png"); Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
        }
    }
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
