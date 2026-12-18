package dev.prostacked.ui

import dev.prostacked.core.PullRequest
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Font
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.*

class PullRequestCellRendererTest {
    @Test fun `first paint initializes accessibility and renders rows without aborting repaint`() {
        SwingUtilities.invokeAndWait {
            val renderer = PullRequestCellRenderer()
            val list = JList<PullRequest>().apply {
                font = Font(Font.DIALOG, Font.PLAIN, 13)
                background = Color(0x1E1F22); foreground = Color(0xDADCE0)
                selectionBackground = Color(0x2D4B76); selectionForeground = Color.WHITE
            }
            val image = BufferedImage(520, 52 * 4, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            listOf("open", "draft", "merged", "closed").forEachIndexed { index, state ->
                val pr = PullRequest(142 + index, "Preserve sign-in sessions when the application restarts", "", "alex", "auth", "main", "head", "base",
                    if (state == "draft") "open" else state, state == "draft", "", "", "acme/app",
                    mergeable = if (index == 0) "clean" else "dirty", createdAt = "2026-12-10T10:00:00Z", commentCount = 4)
                val cell = renderer.getListCellRendererComponent(list, pr, index, index == 1, false) as JPanel
                assertTrue(cell.accessibleContext.accessibleName.contains("4 total PR comments"))
                cell.setSize(520, 52)
                layoutTree(cell)
                val labels = descendants(cell).filterIsInstance<JLabel>()
                val badge = labels.single { it is PullRequestStateBadge }
                if (state == "open") assertFalse(badge.isVisible, "Open is the inbox default and needs no badge")
                else assertEquals(state.replaceFirstChar(Char::uppercaseChar), badge.text)
                assertTrue(labels.any { it.text?.startsWith("#${pr.number}") == true })
                val icon = labels.firstOrNull { it.icon is MergeIndicator }
                when (index) {
                    0 -> assertEquals(MergeIndicator.READY, icon?.icon)
                    1 -> assertContains(icon!!.toolTipText, "Merge conflicts")
                    else -> assertNull(icon)
                }
                val title = labels.single { it.text == pr.title }
                assertTrue(title.width > 0)
                val rowGraphics = graphics.create(0, index * 52, 520, 52)
                cell.paint(rowGraphics)
                rowGraphics.dispose()
            }
            graphics.dispose()
            val output = Path.of("build/reports/ui/pr-rows.png")
            Files.createDirectories(output.parent)
            ImageIO.write(image, "png", output.toFile())
        }
    }
    @Test fun `hover only explains the targeted field in flat and grouped rows`() {
        SwingUtilities.invokeAndWait {
            val pr = PullRequest(8, "Pricing", "", "alex", "pricing", "main", "head", "base",
                "open", false, "", "", "acme/app", mergeable = "clean", checksStatus = "FAILURE", commentCount = 2)
            val group = InboxGroup(dev.prostacked.core.PrStack(4, "main", listOf(dev.prostacked.core.StackLayer(pr.head, pr.number))), listOf(pr))
            for (groups in listOf(emptyMap(), mapOf(pr.number to group))) {
                val list = JList(arrayOf(pr)).apply {
                    cellRenderer = GroupedPullRequestRenderer { groups }
                    fixedCellWidth = 0
                    setSize(500, 200)
                }
                val size = list.getCellBounds(0, 0).size
                val cell = list.cellRenderer.getListCellRendererComponent(list, pr, 0, false, false) as Container
                cell.setSize(size)
                layoutTree(cell)
                val labels = descendants(cell).filterIsInstance<JLabel>()
                fun centre(label: JLabel) = SwingUtilities.convertPoint(label, label.width / 2, label.height / 2, cell)
                val icon = centre(labels.single { it.icon is MergeIndicator })
                val title = centre(labels.single { it.text == pr.title })
                val comments = centre(labels.single { it.text == "2" })
                assertEquals("Checks are failing", list.pullRequestToolTip(icon))
                assertEquals("#8 · Pricing", list.pullRequestToolTip(title))
                assertEquals("2 comments", list.pullRequestToolTip(comments))
                assertNull(list.pullRequestToolTip(java.awt.Point(10, 190)))
            }
        }
    }

    @Test fun `hidden badges from earlier rows do not swallow status and badge tooltips`() {
        SwingUtilities.invokeAndWait {
            val draft = PullRequest(9, "Draft", "", "alex", "d", "main", "head", "base", "open", true, "", "", "acme/app", commentCount = 1)
            val open = PullRequest(8, "Pricing", "", "alex", "pricing", "main", "head", "base",
                "open", false, "", "", "acme/app", mergeable = "clean", checksStatus = "FAILURE", commentCount = 2)
            val list = JList(arrayOf(draft, open)).apply { cellRenderer = PullRequestCellRenderer(); fixedCellWidth = 0; setSize(500, 200) }
            fun tipAt(row: Int, pick: (List<JLabel>) -> JLabel): String? {
                val bounds = list.getCellBounds(row, row)
                val cell = list.cellRenderer.getListCellRendererComponent(list, list.model.getElementAt(row), row, false, false) as Container
                cell.setSize(bounds.size); layoutTree(cell)
                val label = pick(descendants(cell).filterIsInstance<JLabel>())
                val point = SwingUtilities.convertPoint(label, label.width / 2, label.height / 2, cell).apply { translate(bounds.x, bounds.y) }
                return list.pullRequestToolTip(point)
            }
            assertEquals("Draft pull request: not ready for review", tipAt(0) { labels -> labels.single { it is PullRequestStateBadge } })
            // The open row hides its badge; the draft row's stale badge bounds must not hide the status icon tooltip.
            assertEquals("Checks are failing", tipAt(1) { labels -> labels.single { it.icon is MergeIndicator } })
        }
    }
    @Test fun `hovered rows use the platform hover background and selection still wins`() {
        val list = JList(arrayOf("a", "b")).apply { background = Color.WHITE; selectionBackground = Color.BLUE }
        list.putClientProperty(HOVERED_ROW, 1)
        assertEquals(Color.WHITE, list.rowBackground(0, false))
        assertEquals(com.intellij.util.ui.JBUI.CurrentTheme.List.Hover.background(false), list.rowBackground(1, false))
        assertEquals(Color.BLUE, list.rowBackground(1, true))
    }
    @Test fun `trailing icon and comment slots align across rows and zero comments are hidden`() {
        SwingUtilities.invokeAndWait {
            val list = JList<PullRequest>().apply { font = Font(Font.DIALOG, Font.PLAIN, 13) }
            fun pr(number: Int, draft: Boolean, mergeable: String, comments: Int) = PullRequest(number, "Title $number", "", "alex", "h", "main", "head", "base",
                "open", draft, "", "", "acme/app", mergeable = mergeable, commentCount = comments)
            val rows = listOf(pr(1, false, "clean", 2), pr(2, false, "", 14), pr(3, true, "", 0)).mapIndexed { index, value ->
                val cell = PullRequestCellRenderer().getListCellRendererComponent(list, value, index, false, false) as JPanel
                cell.setSize(520, 52); layoutTree(cell)
                descendants(cell).filterIsInstance<JLabel>().let { labels -> labels.single { it.parent.components.lastOrNull() === it && it.parent.components.any { c -> c is PullRequestStateBadge } } to cell }
            }
            val commentX = rows.map { (label, cell) -> SwingUtilities.convertPoint(label, 0, 0, cell).x }
            assertEquals(1, commentX.distinct().size, "Comment counts must share one column: $commentX")
            val zero = rows.last().first
            assertEquals("", zero.text); assertNull(zero.icon)
        }
    }
    @Test fun `created dates are relative with the exact date kept in the tooltip`() {
        val now = java.time.Instant.parse("2026-12-17T12:00:00Z").toEpochMilli()
        val created = createdMillis("2026-12-14T12:00:00Z")!!
        assertEquals(createdMillis("2026-12-14"), java.time.Instant.parse("2026-12-14T00:00:00Z").toEpochMilli())
        assertNull(createdMillis("not a date"))
        assertContains(relativeDate(created, now), "3 days")
    }

    private fun layoutTree(component: Container) {
        component.doLayout()
        component.components.filterIsInstance<Container>().forEach(::layoutTree)
    }
    private fun descendants(component: Container): List<Component> = component.components.flatMap {
        listOf(it) + if (it is Container) descendants(it) else emptyList()
    }
}
