package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import dev.prostacked.core.CreationCommit
import org.junit.jupiter.api.Test
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import javax.swing.*
import kotlin.test.*

class CreationCommitPickerTest {
    @Test fun `commits sort newest first by displayed timestamp with all commits pinned`() {
        SwingUtilities.invokeAndWait {
            val old = CreationCommit("old", "Old", "A", "2026-12-01T17:28:00Z")
            val recent = CreationCommit("recent", "Recent", "A", "2026-12-12T13:03:00Z")
            val newest = CreationCommit("newest", "Newest", "A", "2026-12-12T15:00:00+01:00")
            val unknown = CreationCommit("unknown", "Unknown", "A", "")
            val picker = CommitPopupStep(listOf(recent, old, unknown, newest), old.sha) {}
            assertEquals(listOf(null, "newest", "recent", "old", "unknown"), picker.values.map { it.commit?.sha })
            assertEquals(old, picker.values[picker.defaultOptionIndex].commit)
        }
    }

    @Test fun `native search indexes subject author and full hash and runs selection after dismissal`() {
        val first = CreationCommit("1234567abcdef", "Add pricing", "Alex", "2026-12-12T13:00:00Z")
        val chosen = mutableListOf<CreationCommit?>()
        val picker = CommitPopupStep(listOf(first), null, chosen::add)
        assertTrue(picker.isSpeedSearchEnabled)
        for (query in listOf("pricing", "Alex", first.sha)) {
            assertContains(picker.getIndexedString(picker.values.last()), query)
        }
        for (value in picker.values.reversed()) {
            picker.onChosen(value, true)
            picker.finalRunnable!!.run()
        }
        assertEquals(listOf(first, null), chosen)
    }

    @Test fun `branches share a baseline with the arrow next to the base at narrow and wide sizes`() {
        SwingUtilities.invokeAndWait {
            val base = ActionLink("main").apply { setDropDownLinkIcon(); preferredSize = Dimension(50, 24) }
            val head = ActionLink("demo/live-checkout").apply { setDropDownLinkIcon(); preferredSize = Dimension(180, 24) }
            val row = CreationBranchRow(base, head)
            for (width in listOf(320, 560, 900)) {
                row.setSize(width, 28); row.doLayout()
                assertEquals(base.y + base.height / 2, row.arrow.y + row.arrow.height / 2)
                assertEquals(head.y + head.height / 2, row.arrow.y + row.arrow.height / 2)
                assertEquals(0, head.x, "Head comes first so the row reads head → base")
                assertTrue(row.arrow.x - head.bounds.maxX <= 10)
                assertTrue(base.bounds.maxX <= row.width)
                assertTrue(base.x < 220, "Base should stay next to the head, not in a separate column")
            }
            base.preferredSize = Dimension(700, 24); head.preferredSize = Dimension(700, 24)
            row.setSize(320, 28); row.doLayout()
            assertTrue(base.width > 0 && head.width > 0)
            assertTrue(base.bounds.maxX <= row.width)
        }
    }
    @Test fun `details expand on demand and collapse on a different commit`() {
        SwingUtilities.invokeAndWait {
            val first = CreationCommit("abc", "Long subject ".repeat(12), "Victor", "2026-12-12T13:00:00Z")
            val panel = CommitCaption()
            fun descendants(c: Container): List<Component> = c.components.flatMap {
                listOf(it) + if (it is Container) descendants(it) else emptyList()
            }
            panel.display(first)
            val components = descendants(panel)
            val toggle = components.filterIsInstance<ActionLink>().single()
            val full = components.filterIsInstance<JTextArea>().single()
            assertFalse(full.isVisible)
            fun layout(c: Container) {
                c.doLayout()
                c.components.filterIsInstance<Container>().forEach(::layout)
            }
            panel.setSize(300, panel.preferredSize.height)
            layout(panel)
            val collapsed = panel.preferredSize.height
            toggle.doClick()
            assertTrue(panel.preferredSize.height > collapsed * 2)
            panel.display(first)
            assertTrue(full.isVisible && full.lineWrap)
            assertEquals(first.subject, full.text)
            assertTrue(components.filterIsInstance<JLabel>().any { it.isVisible && it.text == first.byline() })
            assertEquals("Hide details", toggle.text)
            panel.display(first.copy(sha = "new"))
            assertFalse(full.isVisible)
            assertEquals("Show details", toggle.text)
            panel.display(null)
            assertFalse(panel.isVisible)
        }
    }

    @Test fun `hover highlights independently from the checked commit`() {
        SwingUtilities.invokeAndWait {
            val commit = CreationCommit("abc", "Some change", "Alex", "2026-12-12T13:00:00Z")
            val step = CommitPopupStep(listOf(commit), commit.sha) {}
            val list = JList(step.values.toTypedArray())
            val renderer = step.renderer()
            fun render(index: Int, hover: Boolean) = renderer.getListCellRendererComponent(
                list, step.values[index], index, hover, false) as Container
            fun labels(c: Container): List<JLabel> = c.components.filterIsInstance<JLabel>() +
                c.components.filterIsInstance<Container>().flatMap(::labels)
            val hovered = render(0, true) as com.intellij.ui.popup.list.SelectablePanel
            assertEquals(list.selectionBackground, hovered.selectionColor)
            assertTrue(labels(hovered).none { it.icon != null })
            val checked = labels(render(1, false))
            assertTrue(checked.any { it.icon != null })
            assertTrue(checked.any { it.text == commit.subject })
            assertTrue(checked.any { it.text == commit.byline() })
        }
    }
}
