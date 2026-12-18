package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Container
import java.awt.Color
import java.awt.image.BufferedImage
import javax.swing.*
import kotlin.test.*

class StackLayerRendererTest {
    @Test fun `stack rows lead with the PR title then number branch and counts for selected and unselected layers`() {
        SwingUtilities.invokeAndWait {
            val layer = StackLayer("feature/pricing-with-a-very-long-branch-name-that-will-truncate", 2, "open", "Calculate pricing")
            val details = StackLayerDetails(layer, false, 21, 1, "FAILURE", counts = StackLayerCounts(3, 2))
            val rows = listOf(StackDisplayRow(layer.branch, details, first = true, head = true), StackDisplayRow("main", base = true, last = true))
            val list = SoftSelectionList(DefaultListModel<StackDisplayRow>().apply { addAll(rows) }).apply {
                background = Color.BLACK
            }
            val renderer = StackLayerRenderer()
            fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            for (width in listOf(320, 480)) for (selected in listOf(false, true)) rows.forEachIndexed { index, row ->
                val panel = renderer.getListCellRendererComponent(list, row, index, selected, false) as JPanel
                assertEquals(if (selected) list.selectionBackground else Color.BLACK, panel.background)
                panel.setSize(width, panel.preferredSize.height); repeat(3) { layout(panel) }
                val labels = descendants(panel).filterIsInstance<JLabel>()
                fun bounds(label: JLabel) = SwingUtilities.convertRectangle(label.parent, label.bounds, panel)
                if (row.base) {
                    assertTrue(labels.any { it.text == "main" && it.toolTipText == "Base branch · main" })
                    assertTrue(labels.none { it is PullRequestStateBadge })
                    return@forEachIndexed
                }
                val title = labels.single { it.text == layer.title }
                val meta = labels.single { it.text == "#2 · ${layer.branch}" }
                val current = labels.single { it.text == "Current" }
                val counts = labels.single { it.text == "3 files · 2 commits" }
                val added = labels.single { it.text == "+21" }
                val deleted = labels.single { it.text == "−1" }
                val status = labels.single { it.icon == MergeIndicator.BLOCKED }
                // Readiness is a mark, not a pill; only unusual states keep a badge.
                assertTrue(labels.none { it is PullRequestStateBadge })
                assertEquals("Checks are failing", status.toolTipText)
                assertEquals("3 files changed · 2 commits", counts.toolTipText)
                assertEquals("21 lines added", added.toolTipText)
                assertTrue(bounds(title).width > 0 && bounds(title).maxX < bounds(status).x)
                assertTrue(bounds(status).maxX <= panel.width)
                assertTrue(bounds(meta).maxX < bounds(current).x && bounds(current).maxX <= panel.width)
                assertTrue(bounds(title).maxY <= bounds(meta).y && bounds(meta).maxY <= bounds(counts).y)
                assertTrue(bounds(counts).maxX < bounds(added).x && bounds(added).maxX < bounds(deleted).x)
                assertTrue(bounds(counts).maxY < panel.height)
            }
        }
    }

    @Test fun `hovering a stack row explains each mark and falls back to the row summary`() {
        SwingUtilities.invokeAndWait {
            val layer = StackLayer("feature/pricing", 2, "open", "Calculate pricing")
            val rows = listOf(StackDisplayRow(layer.branch, StackLayerDetails(layer, false, 3, 1, "PENDING", reviewDecision = "REVIEW_REQUIRED", mergeState = "BLOCKED"), first = true, head = true),
                StackDisplayRow("main", base = true, last = true))
            val list = SoftSelectionList(DefaultListModel<StackDisplayRow>().apply { addAll(rows) }).apply {
                cellRenderer = StackLayerRenderer(); fixedCellWidth = 0; setSize(400, 200)
            }
            val bounds = list.getCellBounds(0, 0)
            val y = com.intellij.util.ui.JBUI.scale(8) + list.getFontMetrics(list.font).height / 2
            assertEquals("Currently checked out", list.rendererToolTip(java.awt.Point(com.intellij.util.ui.JBUI.scale(10), y), inherit = true))
            assertEquals("Checks pending · Required approval pending", list.rendererToolTip(java.awt.Point(bounds.width - com.intellij.util.ui.JBUI.scale(24), y), inherit = true))
            assertEquals("feature/pricing · Checks pending · Required approval pending", list.rendererToolTip(java.awt.Point(bounds.width / 2, bounds.height - 2), inherit = true))
        }
    }

    @Test fun `layer marks follow the inbox and the summary counts only what can merge`() {
        fun row(checks: String, merge: String = "CLEAN", review: String = "", draft: Boolean = false, state: String = "open", pr: Int? = 1) =
            StackDisplayRow("b$pr", StackLayerDetails(StackLayer("b$pr", pr, state, "T"), draft, checks = checks, mergeState = merge, reviewDecision = review))
        assertEquals(MergeIndicator.READY, row("SUCCESS").status()?.kind)
        assertEquals("Ready to merge · Checks passed", row("SUCCESS").status()?.explanation)
        assertEquals(MergeIndicator.BLOCKED, row("SUCCESS", merge = "DIRTY").status()?.kind)
        assertEquals(MergeIndicator.WAITING, row("PENDING", merge = "BLOCKED").status()?.kind)
        assertNull(row("SUCCESS", draft = true).status())
        assertNull(row("SUCCESS", state = "merged").status())
        assertNull(row("", pr = null).status())
        assertEquals(MergeIndicator.WAITING, row("SUCCESS").copy(downstackBlocker = "Blocked by PR #1 — Still a draft.").status()?.kind)

        val stack = PrStack(9, "main", listOf(StackLayer("a", 1, "merged", "A"), StackLayer("b", 2, "open", "B"), StackLayer("c", 3, "open", "C")))
        val details = StackDetails(stack, listOf(StackLayerDetails(stack.layers[0]),
            StackLayerDetails(stack.layers[1], false, checks = "SUCCESS", mergeState = "CLEAN"),
            StackLayerDetails(stack.layers[2], true, checks = "SUCCESS", mergeState = "DRAFT")), "c")
        assertEquals("1 of 2 ready · on main · 1 merged · 1 draft", stackSummary(stack, details, stackDisplayRows(stack, details, "c")))
        assertEquals("3 layers on main", stackSummary(stack, null, stackDisplayRows(stack, null, "c")))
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
