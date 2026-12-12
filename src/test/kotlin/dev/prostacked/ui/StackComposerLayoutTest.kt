package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Container
import javax.swing.SwingUtilities
import kotlin.test.assertTrue

class StackComposerLayoutTest {
    @Test fun `long branch names cannot wrap the base selector under search`() {
        SwingUtilities.invokeAndWait {
            val panel = StackComposerPanel(listOf("main", "feature/" + "long-branch-name-".repeat(12)), "main")
            fun layout(container: Container) {
                container.doLayout()
                container.components.filterIsInstance<Container>().forEach(::layout)
            }
            for (width in listOf(400, 620)) {
                panel.setSize(width, 400); layout(panel)
                val base = SwingUtilities.convertRectangle(panel.base.parent, panel.base.bounds, panel)
                val search = SwingUtilities.convertRectangle(panel.search.parent, panel.search.bounds, panel)
                assertTrue(base.height >= panel.base.preferredSize.height)
                assertTrue(base.y + base.height < search.y)
                assertTrue(base.x + base.width <= panel.width)
            }
        }
    }
}
