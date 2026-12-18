package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.UnknownFileType
import dev.prostacked.core.reviewContextFiles
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.awt.event.MouseEvent
import javax.swing.*
import kotlin.test.*

class ProjectContextPickerTest {
    @TempDir lateinit var root: Path

    @Test fun `mac picker preserves external paths and treats cancellation as empty`() {
        assertTrue(macContextPaths("[]").isEmpty())
        assertEquals(listOf(Path.of("/Users/Shared/brief notes.md"), Path.of("/tmp/é\n.txt")),
            macContextPaths("""["/Users/Shared/brief notes.md","/tmp/é\n.txt"]"""))
    }

    @Test fun `unknown attachment types use a document icon and recognized types keep their icons`() {
        assertSame(AllIcons.FileTypes.Text, contextFileIcon(UnknownFileType.INSTANCE))
        val image = ImageIcon()
        val known = object : FileType by UnknownFileType.INSTANCE {
            override fun getIcon() = image
        }
        assertSame(image, contextFileIcon(known))
        val missing = object : FileType by UnknownFileType.INSTANCE {
            override fun getIcon() = AllIcons.FileTypes.Unknown
        }
        assertSame(AllIcons.FileTypes.Text, contextFileIcon(missing))
    }

    @Test fun `search stays in the dialog focus hierarchy and dismiss removes the overlay`() {
        SwingUtilities.invokeAndWait {
            val pane = JRootPane()
            val layers = pane.layeredPane
            layers.setSize(600, 400)
            val plus = JButton("+")
            pane.contentPane.add(plus)
            val search = JTextField()
            val dismiss = showContextOverlay(plus, search)
            assertSame(plus.rootPane, search.rootPane)
            assertEquals(JLayeredPane.POPUP_LAYER, layers.getLayer(search.parent))
            search.parent.doLayout()
            assertTrue(search.width > 0)
            dismiss()
            assertNull(search.rootPane)
        }
    }

    @Test fun `browse one level at a time and search by nested path ignoring case`() {
        val src = Files.createDirectory(root.resolve("src"))
        val nested = Files.createDirectory(src.resolve("model"))
        val file = Files.writeString(nested.resolve("Price.kt"), "data")
        val readme = Files.writeString(root.resolve("README.md"), "notes")
        assertEquals(listOf(ContextEntry(src, true), ContextEntry(readme, false)), contextEntries(root, ""))
        assertEquals(listOf(ContextEntry(nested, true)), contextEntries(src, ""))
        assertEquals(listOf(ContextEntry(file, false)), contextEntries(root, "MODEL/price"))
        assertTrue(contextEntries(nested, "readme").isEmpty())
        assertEquals(listOf(file.toRealPath().toString()), reviewContextFiles(listOf(src), root, emptyList()))
    }

    @Test fun `search includes dot folders but skips git internals and symbolic links`() {
        val project = Files.createDirectory(root.resolve("app"))
        val internal = Files.createDirectory(project.resolve(".git"))
        val workflows = Files.createDirectory(project.resolve(".github"))
        Files.writeString(internal.resolve("config"), "private")
        Files.createSymbolicLink(project.resolve("config"), root)
        val config = Files.writeString(workflows.resolve("config.yml"), "data")
        assertEquals(listOf(ContextEntry(config, false)), contextEntries(project, "config"))
        assertTrue(contextEntries(project, "config") { true }.isEmpty())
    }

    @Test fun `attachment options highlight the hovered row and only project files drill down`() {
        SwingUtilities.invokeAndWait {
            val list = JList(ContextSource.entries.toTypedArray()).apply {
                fixedCellHeight = 26
                fixedCellWidth = 320
                setSize(320, 90)
            }
            installContextHover(list)
            fun hover(y: Int) = list.dispatchEvent(MouseEvent(list, MouseEvent.MOUSE_MOVED, 0L, 0, 12, y, 0, false))
            hover(38)
            assertEquals(ContextSource.LOCAL, list.selectedValue)
            assertFalse(list.selectedValue.drillDown)
            hover(10)
            assertEquals(ContextSource.PROJECT, list.selectedValue)
            assertTrue(list.selectedValue.drillDown)
            hover(80)
            assertEquals(ContextSource.PROJECT, list.selectedValue)
            // Stop the shared tooltip timer started by the hover events.
            javax.swing.ToolTipManager.sharedInstance().mousePressed(MouseEvent(list, MouseEvent.MOUSE_PRESSED, 0L, 0, 12, 80, 1, false))
        }
    }
}
