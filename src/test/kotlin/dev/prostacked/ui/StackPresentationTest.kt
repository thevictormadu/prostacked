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
    @Test fun `stack browser link uses the stack number and repository host only for published stacks`() {
        val repo = Repository(Path.of("/tmp/demo"), "owner", "project")
        val state = WorkspaceState(repository = repo, stack = stack)
        assertEquals("https://github.com/owner/project/stack/4", state.stackBrowserUrl())
        val pr = DemoData.state(repo.root).pulls.first().copy(number = 1, url = "https://git.example.org/owner/project/pull/1")
        assertEquals("https://git.example.org/owner/project/stack/4", state.copy(pulls = listOf(pr)).stackBrowserUrl())
        assertNull(state.copy(stack = stack.copy(number = null)).stackBrowserUrl())
        assertNull(state.copy(repository = null).stackBrowserUrl())
    }

    @Test fun `stack PR links cover every published layer from the first layer up`() {
        val repo = Repository(Path.of("/tmp/demo"), "owner", "project")
        val state = WorkspaceState(repository = repo)
        val withLocalLayer = stack.copy(layers = stack.layers + StackLayer("local-only", null))
        assertEquals((1..3).map { "https://github.com/owner/project/pull/$it" }, state.stackPullRequestUrls(withLocalLayer))
        assertEquals("https://github.com/owner/project/stack/4", state.stackBrowserUrl(stack), "The inbox has no open stack of its own")
        assertEquals(emptyList(), state.stackPullRequestUrls(null))
        assertEquals(emptyList(), state.copy(repository = null).stackPullRequestUrls(stack))
    }

    @Test fun `conflict and readiness badges appear together and clear after refresh`() {
        SwingUtilities.invokeAndWait {
            val layer = stack.layers.first()
            for (state in listOf("DIRTY", "CLEAN")) {
                val detail = StackLayerDetails(layer, draft = false, mergeState = state, checks = "SUCCESS")
                val row = StackDisplayRow(layer.branch, detail)
                val cell = StackLayerRenderer().getListCellRendererComponent(JList(), row, 0, false, false)
                val labels = labels(cell as Container)
                assertEquals(state == "DIRTY", "Conflicts" in labels.map { it.text })
                assertTrue(labels.any { it.icon == if (state == "DIRTY") MergeIndicator.BLOCKED else MergeIndicator.READY })
            }
        }
    }

    @Test fun `search matches stack number base branch PR number and title`() {
        for (query in listOf("#4", "MAIN", "pricing", "#3", "idempotency")) assertEquals(listOf(stack), filterStacks(listOf(stack), query))
        assertTrue(filterStacks(listOf(stack), "unrelated").isEmpty())
    }
    @Test fun `merged history collapses without changing the underlying stack or active order`() {
        val layers = stack.layers.mapIndexed { index, layer -> if (index < 2) layer.copy(state = "merged") else layer }
        val all = stackDisplayRows(stack.copy(layers = layers), null, layers.last().branch)
        val collapsed = stackOverviewRows(all, emptySet())
        assertEquals(3, collapsed.size)
        assertEquals(all.first(), collapsed.first())
        assertTrue(collapsed.last().base)
        val group = collapsed[1]
        assertEquals(2, group.mergedCount)
        assertFalse(group.expanded)
        assertNull(group.details)
        val expanded = stackOverviewRows(all, setOf(group.branch))
        assertTrue(expanded[1].expanded)
        assertEquals(all, expanded.filter { it.mergedCount == 0 })
        val unmerged = stackDisplayRows(stack, null, "main")
        assertEquals(unmerged, stackOverviewRows(unmerged, emptySet()))
        SwingUtilities.invokeAndWait {
            val cell = StackLayerRenderer().getListCellRendererComponent(JList(), group, 1, false, false)
            assertEquals("Show merged layers", (cell as JPanel).toolTipText)
        }
    }

    @Test fun `local branch pruning is opt in and unavailable for unsafe previews`() {
        SwingUtilities.invokeAndWait {
            val choice = StackPruneControl(StackPrunePreview(mapOf("one" to "tip")))
            assertFalse(choice.selected)
            choice.checkbox.doClick()
            assertTrue(choice.selected)
            assertFalse(StackPruneControl(StackPrunePreview()).checkbox.isEnabled)
            assertFalse(StackPruneControl(StackPrunePreview(blocker = "unpublished")).checkbox.isEnabled)
        }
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
    @Test fun `branch composer offers the current branch first only when it can become a layer and labels remote-only branches`() {
        SwingUtilities.invokeAndWait {
            fun available(panel: StackComposerPanel) = (0 until panel.available.model.size).map { panel.available.model.getElementAt(it) }
            val details = ComposerBranches(remoteOnly = setOf("theirs"), current = "mine", defaultBranch = "main")
            val panel = StackComposerPanel(listOf("theirs", "main", "mine"), "main", details = details)
            assertEquals(listOf("mine", "theirs"), available(panel))
            assertEquals("current", panel.branchDetail("mine", forBase = false))
            assertEquals("default", panel.branchDetail("main", forBase = true))
            assertEquals("remote", panel.branchDetail("theirs", forBase = false))
            panel.addChoice("theirs"); panel.addChoice("mine")
            assertEquals(listOf("theirs"), panel.remotePlan)
            val occupied = StackComposerPanel(listOf("theirs", "main", "mine"), "main", setOf("mine"), details = details)
            assertEquals(listOf("theirs"), available(occupied))
        }
    }
    @Test fun `graph rows retain readable titles stats and badges at sidebar width`() {
        SwingUtilities.invokeAndWait {
            val details = StackDetails(stack, stack.layers.mapIndexed { i, layer -> StackLayerDetails(layer, i < 2, 21 + i * 7, i, "FAILURE", i == 0, StackLayerCounts(4 - i, i + 1)) }, "demo/live-pricing")
            val rows = stackDisplayRows(stack, details, details.branch)
            val list = SoftSelectionList(DefaultListModel<StackDisplayRow>()).apply {
                font = Font(Font.DIALOG, Font.PLAIN, 13); background = Color(0x1E1F22); foreground = Color(0xDADCE0)
                selectionBackground = Color(0x2D4B76); selectionForeground = Color.WHITE
            }
            val cells = rows.mapIndexed { i, row ->
                StackLayerRenderer().getListCellRendererComponent(list, row, i, row.head, false) as JPanel
            }
            val image = BufferedImage(550, cells.sumOf { it.preferredSize.height }, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            var y = 0
            rows.forEachIndexed { i, row ->
                val cell = cells[i]
                cell.setSize(image.width, cell.preferredSize.height); layout(cell)
                val title = labels(cell).single { it.text == (row.details?.layer?.title ?: row.branch) }
                assertTrue(title.width > 100, "Title should have readable space")
                if (!row.base) assertTrue(labels(cell).any { it.icon == MergeIndicator.BLOCKED && it.toolTipText.orEmpty().contains("ail") })
                val g = graphics.create(0, y, cell.width, cell.height); cell.paint(g); g.dispose()
                y += cell.height
            }
            graphics.dispose()
            val output = Path.of("build/reports/ui/stack-layers.png"); Files.createDirectories(output.parent); ImageIO.write(image, "png", output.toFile())
        }
    }
    private fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
    private fun labels(c: Container): List<JLabel> = c.components.flatMap { (if (it is JLabel) listOf(it) else emptyList()) + if (it is Container) labels(it) else emptyList() }
}
