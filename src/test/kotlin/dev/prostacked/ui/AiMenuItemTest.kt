package dev.prostacked.ui

import java.awt.image.BufferedImage
import java.awt.event.MouseEvent
import javax.swing.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class AiMenuItemTest {
    @Test fun `highlight follows menu navigation independently of provider checkmark`() {
        SwingUtilities.invokeAndWait {
            val active = AiMenuItem("GitHub Copilot", checked = true)
            val other = AiMenuItem("Codex")
            val menu = JPopupMenu().apply { add(active); add(other) }
            fun background(item: AiMenuItem): Int {
                item.setSize(220, item.preferredSize.height)
                val image = BufferedImage(item.width, item.height, BufferedImage.TYPE_INT_ARGB)
                val g = image.createGraphics()
                try { item.paint(g) } finally { g.dispose() }
                return image.getRGB(8, item.height / 2)
            }
            val manager = MenuSelectionManager.defaultManager()
            val normal = background(active)
            val highlight = UIManager.getColor("List.selectionBackground").rgb
            try {
                manager.selectedPath = arrayOf<MenuElement>(menu, active)
                assertEquals(highlight, background(active))
                other.dispatchEvent(MouseEvent(other, MouseEvent.MOUSE_ENTERED, 0L, 0, 8, 8, 0, false))
                assertEquals(normal, background(active))
                assertEquals(highlight, background(other))
                assertEquals("Selected provider", active.accessibleContext.accessibleDescription)
                other.isEnabled = false
                assertNotEquals(highlight, background(other))
            } finally {
                manager.clearSelectedPath()
            }
        }
    }
}
