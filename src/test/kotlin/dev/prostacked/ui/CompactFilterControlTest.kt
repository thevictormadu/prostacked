package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Container
import java.awt.Font
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.*

class CompactFilterControlTest {
    @Test fun `default filters fit one row at screenshot width and wrap only when necessary`() {
        SwingUtilities.invokeAndWait {
            val row = JPanel(FilterWrapLayout()).apply { background = Color(0x1E1F22) }
            val controls = listOf("Group", "State", "Author", "Review", "Sort").map { name ->
                CompactFilterControl(name, { error("Popup should not open during layout") }) {}.apply {
                    components.forEach { it.font = Font(Font.DIALOG, Font.PLAIN, 13) }
                    if (name == "State") showValue("Open")
                    row.add(this)
                }
            }
            row.setSize(JBUI.scale(480), JBUI.scale(40))
            row.setSize(row.width, row.preferredSize.height)
            layoutTree(row)
            assertEquals(1, controls.map { it.y }.distinct().size, "All five toolbar controls should fit in a 480px content area")
            assertTrue(controls.all { it.x + it.width <= row.width })
            assertTrue(row.height <= JBUI.scale(32), "A single filter row should stay compact")
            val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_RGB)
            val g = image.createGraphics(); row.paint(g); g.dispose()
            val output = Path.of("build/reports/ui/pr-filters.png")
            Files.createDirectories(output.parent); ImageIO.write(image, "png", output.toFile())

            row.setSize(JBUI.scale(260), row.height)
            row.setSize(row.width, row.preferredSize.height)
            layoutTree(row)
            assertTrue(controls.map { it.y }.distinct().size > 1)
            assertTrue(controls.all { it.x + it.width <= row.width && it.y + it.height <= row.height }, "Wrapped controls must stay visible")
        }
    }
    @Test fun `selected values stay compact and expose a working clear action`() {
        SwingUtilities.invokeAndWait {
            var clears = 0
            val control = CompactFilterControl("Author", { error("Unexpected popup") }) { clears++ }
            control.showValue("averylongauthornamethatmustnotstretchthetoolbar")
            val actions = control.components.filterIsInstance<ActionLink>()
            assertEquals("Author: averylongauthorn…", actions.first().text)
            val clear = actions.single { it.accessibleContext.accessibleName == "Clear author filter" }
            assertTrue(clear.isVisible)
            assertSame(AllIcons.General.InlineClose, clear.icon)
            assertNull(actions.first().icon, "The text must not retain a second dropdown icon")
            clear.doClick()
            assertEquals(1, clears)
            control.showValue(null)
            assertTrue(clear.isVisible)
            assertSame(AllIcons.General.ChevronDown, clear.icon)
            assertEquals("Choose author", clear.accessibleContext.accessibleName)
            assertEquals("Author", actions.first().text)
            val withDefault = CompactFilterControl("Show", { error("Unexpected popup") }, "All") {}
            assertEquals("Show: All", withDefault.components.filterIsInstance<ActionLink>().first().text)
        }
    }
    private fun layoutTree(component: Container) {
        component.doLayout()
        component.components.filterIsInstance<Container>().forEach(::layoutTree)
    }
}
