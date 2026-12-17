package dev.prostacked.ui

import com.intellij.icons.AllIcons
import org.junit.jupiter.api.Test
import java.awt.Component
import java.awt.Container
import java.nio.file.Path
import javax.swing.*
import kotlin.test.*

class PopupRowTest {
    private fun layout(row: Component): List<Component> {
        fun visit(c: Component): List<Component> {
            c.doLayout()
            return listOf(c) + if (c is Container) c.components.flatMap(::visit) else emptyList()
        }
        row.setSize(260, row.preferredSize.height)
        return visit(row)
    }

    @Test fun `a deep project path leaves the folder name and arrow visible`() {
        SwingUtilities.invokeAndWait {
            val root = Path.of("project")
            val entry = ContextEntry(root.resolve("src/very/long/path/to/a/nested/folder"), true)
            val list = JList<ContextChoice>().apply { setSize(260, 120) }
            val renderer = contextRenderer(root)
            val row = renderer.getListCellRendererComponent(list, entry, 0, true, false)
            val labels = layout(row).filterIsInstance<JLabel>()
            val title = labels.single { it.text == entry.label }
            assertSame(AllIcons.Nodes.Folder, title.icon)
            assertTrue(title.width > title.icon.iconWidth)
            val path = labels.single { it.text == root.relativize(entry.path).toString() }
            assertTrue(path.width in 1..list.width / 3)
            assertEquals(list.selectionForeground, path.foreground)
            val arrow = labels.single { it.icon === AllIcons.General.ArrowRight }
            assertTrue(arrow.x >= path.x + path.width)
        }
    }
}
