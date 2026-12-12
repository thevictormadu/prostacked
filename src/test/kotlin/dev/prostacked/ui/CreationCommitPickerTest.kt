package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import com.intellij.ui.JBColor
import dev.prostacked.core.CreationCommit
import org.junit.jupiter.api.Test
import java.awt.Dimension
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Container
import java.awt.image.BufferedImage
import java.awt.event.ActionEvent
import javax.swing.*
import javax.imageio.ImageIO
import java.nio.file.Path
import kotlin.test.*

class CreationCommitPickerTest {
    @Test fun `commits sort newest first by displayed timestamp with all commits pinned`() {
        SwingUtilities.invokeAndWait {
            val old = CreationCommit("old", "Old", "A", "2026-12-01T17:28:00Z")
            val recent = CreationCommit("recent", "Recent", "A", "2026-12-12T13:03:00Z")
            val newest = CreationCommit("newest", "Newest", "A", "2026-12-12T15:00:00+01:00")
            val unknown = CreationCommit("unknown", "Unknown", "A", "")
            val picker = CreationCommitPicker(listOf(recent, old, unknown, newest), old.sha) {}
            fun shas() = (0 until picker.list.model.size).map { picker.list.model.getElementAt(it).commit?.sha }
            assertEquals(listOf(null, "newest", "recent", "old", "unknown"), shas())
            assertEquals(old.sha, picker.list.selectedValue.commit?.sha)
            picker.search.text = "A"
            assertEquals(listOf(null, "newest", "recent", "old", "unknown"), shas())
        }
    }
    @Test fun `commit search matches subject author and hash and can restore all commits`() {
        SwingUtilities.invokeAndWait {
            val first = CreationCommit("1234567abcdef", "Add pricing", "Alex", "2026-12-12T13:00:00Z")
            val second = CreationCommit("7654321abcdef", "Fix checkout", "Sam", "2026-12-12T14:00:00Z")
            val chosen = mutableListOf<CreationCommit?>()
            val picker = CreationCommitPicker(listOf(second, first), null, chosen::add)
            fun select() = picker.list.actionMap.get("chooseCommit").actionPerformed(ActionEvent(picker.list, 0, ""))
            for (query in listOf("pricing", "alex", "1234567")) {
                picker.search.text = query
                assertEquals(2, picker.list.model.size)
                select(); assertEquals(first, chosen.last())
            }
            picker.search.text = "no matching commit"
            assertEquals(1, picker.list.model.size)
            select(); assertNull(chosen.last())
            picker.search.text = ""; picker.list.selectedIndex = 1; select(); assertEquals(second, chosen.last())
        }
    }
    @Test fun `branches share a baseline with the arrow next to the base at narrow and wide sizes`() {
        SwingUtilities.invokeAndWait {
            val base = ActionLink("main ▾").apply { preferredSize = Dimension(50, 24) }
            val head = ActionLink("demo/live-checkout ▾").apply { preferredSize = Dimension(180, 24) }
            val row = CreationBranchRow(base, head)
            for (width in listOf(320, 560, 900)) {
                row.setSize(width, 28); row.doLayout()
                assertEquals(base.y + base.height / 2, row.arrow.y + row.arrow.height / 2)
                assertEquals(head.y + head.height / 2, row.arrow.y + row.arrow.height / 2)
                assertTrue(row.arrow.x - base.bounds.maxX <= 10)
                assertTrue(head.bounds.maxX <= row.width)
                assertTrue(head.x < 100, "Head should stay next to the base, not in a separate column")
            }
            base.preferredSize = Dimension(700, 24); head.preferredSize = Dimension(700, 24)
            row.setSize(320, 28); row.doLayout()
            assertTrue(base.width > 0 && head.width > 0)
            assertTrue(head.bounds.maxX <= row.width)
        }
    }
    @Test fun `render the compact branch header and commit flyout`() {
        SwingUtilities.invokeAndWait {
            val colors = mapOf("Panel.background" to Color(0x1E1F22), "List.background" to Color(0x25262A),
                "Label.foreground" to Color(0xDFE1E5), "List.foreground" to Color(0xDFE1E5), "List.selectionBackground" to Color(0x2E436E),
                "List.selectionForeground" to Color(0xFFFFFF))
            val previous = colors.mapValues { UIManager.get(it.key) }; val dark = !JBColor.isBright()
            try {
                JBColor.setDark(true); colors.forEach { (key, value) -> UIManager.put(key, value) }
                val first = CreationCommit("de25a330001", "Demo: add product catalog and passing fixture tests", "Victor Madu", "2026-12-12T13:01:00Z")
                val second = CreationCommit("6e01eff0001", "Demo: add checkout with intentional retry idempotency defect", "Victor Madu", "2026-12-12T13:01:00Z")
                val picker = CreationCommitPicker(listOf(second, first), first.sha) {}
                assertEquals(2, picker.list.selectedIndex)
                val header = CreationBranchRow(ActionLink("main ▾"), ActionLink("demo/live-checkout ▾"))
                val root = JPanel(BorderLayout(0, 12)).apply { border = BorderFactory.createEmptyBorder(12, 12, 12, 12); add(header, BorderLayout.NORTH); add(picker) }
                root.setSize(520, 330)
                fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
                repeat(3) { layout(root) }
                val cell = picker.list.cellRenderer.getListCellRendererComponent(picker.list, picker.list.model.getElementAt(1), 1, false, false) as Container
                fun labels(c: Container): List<JLabel> = c.components.flatMap { (if (it is JLabel) listOf(it) else emptyList()) + (if (it is Container) labels(it) else emptyList()) }
                assertTrue(labels(cell).any { it.text == second.subject && it.width > 0 })
                assertTrue(labels(cell).any { it.text?.contains("Victor Madu") == true && it.width > 0 })
                val image = BufferedImage(root.width, root.height, BufferedImage.TYPE_INT_RGB)
                image.createGraphics().let { root.paint(it); it.dispose() }
                ImageIO.write(image, "png", Path.of("/tmp/prostacked-commit-picker.png").toFile())
                assertTrue(header.arrow.x < 100)
                assertTrue(picker.list.width > 400)
            } finally {
                previous.forEach { (key, value) -> UIManager.put(key, value) }; JBColor.setDark(dark)
            }
        }
    }
}
