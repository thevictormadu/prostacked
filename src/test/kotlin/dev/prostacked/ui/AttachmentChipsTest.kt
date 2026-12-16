package dev.prostacked.ui

import com.intellij.util.ui.JBUI
import org.junit.jupiter.api.Test
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.*

class AttachmentChipsTest {
    @Test fun `attachments flow across a row and wrap at the available viewport width`() {
        SwingUtilities.invokeAndWait {
            val panel = AttachmentChips()
            val chips = listOf(145, 120, 140).map { width ->
                JPanel().apply { preferredSize = JBUI.size(width, 28) }.also(panel::add)
            }
            val initial = panel.preferredSize.height
            fun layout(width: Int) {
                panel.setSize(JBUI.scale(width), panel.preferredSize.height)
                panel.setSize(panel.width, panel.preferredSize.height)
                panel.doLayout()
                assertTrue(chips.all { it.x + it.width <= panel.width && it.y + it.height <= panel.height })
            }
            assertTrue(panel.scrollableTracksViewportWidth)
            layout(560)
            assertEquals(initial, panel.height)
            assertEquals(1, chips.map { it.y }.distinct().size)
            assertTrue(chips.zipWithNext().all { (left, right) -> left.x + left.width < right.x })
            layout(310)
            assertEquals(chips[0].y, chips[1].y)
            assertTrue(chips[2].y > chips[1].y)
            assertTrue(panel.height > initial)
            layout(560)
            assertEquals(initial, panel.height)
            assertEquals(chips[0].y, chips[2].y)
        }
    }
}
