package dev.prostacked.ui

import dev.prostacked.core.PrStack
import dev.prostacked.core.StackLayer
import dev.prostacked.core.StackPrunePreview
import org.junit.jupiter.api.Test
import java.awt.Container
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class OperationDialogPanelTest {
    @Test fun `cleanup checkbox aligns with the dialog and the explanation is indented`() {
        SwingUtilities.invokeAndWait {
            val cleanup = StackPruneControl(StackPrunePreview(mapOf("demo/live-catalog" to "tip")), true, "main")
            val panel = OperationDialogPanel("Merge this pull request.", choice = "Merge method" to JComboBox(arrayOf("squash")),
                cleanup = cleanup, command = listOf("gh", "pr", "merge", "42"))
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            panel.setSize(panel.preferredSize)
            repeat(3) { layout(panel) }
            val checkbox = cleanup.checkbox
            assertFalse(cleanup.selected)
            assertEquals("Delete local branch after merge", checkbox.text)
            assertEquals(0, SwingUtilities.convertPoint(checkbox, 0, 0, panel).x)
            val names = cleanup.components.filterIsInstance<JScrollPane>().single().viewport.view as JTextArea
            assertContains(names.text, "Switch to main")
            val origin = SwingUtilities.convertPoint(names, 0, 0, cleanup)
            assertTrue(origin.y >= checkbox.height)
            assertTrue(origin.x > 0 && origin.x < 45)
            assertTrue(names.height > 0)
            val image = BufferedImage(panel.width, panel.height, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().let { it.color = java.awt.Color.WHITE; it.fillRect(0, 0, image.width, image.height); panel.paint(it); it.dispose() }
            val directory = Files.createDirectories(Path.of("build/reports/ui"))
            ImageIO.write(image, "png", directory.resolve("merge-cleanup.png").toFile())
        }
    }

    @Test fun `partial operation preview keeps the immediate parent beneath affected layers`() {
        SwingUtilities.invokeAndWait {
            val stack = PrStack(4, "main", listOf(StackLayer("catalog", 1), StackLayer("pricing", 2), StackLayer("checkout", 3)))
            val panel = OperationDialogPanel("Rebase the selected layer and the layers above it.",
                listOf("Checkout" to "checkout", "Repository" to "owner/project"), stack, listOf("pricing", "checkout"), command = listOf("gh", "stack", "sync", "--remote", "origin"))
            fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
            val layerLabels = descendants(panel).filterIsInstance<JLabel>().map { it.text }
                .filter { it in setOf("checkout", "pricing", "catalog") }
            assertEquals(listOf("checkout", "pricing", "catalog"), layerLabels)
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            panel.setSize(panel.preferredSize); repeat(3) { layout(panel) }
            assertTrue(panel.height < 650)
            val command = descendants(panel).filterIsInstance<DialogCommandText>().single()
            assertEquals("$ gh stack sync --remote origin", command.text)
            val footer = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, command)
            val bounds = SwingUtilities.convertRectangle(footer.parent, footer.bounds, panel)
            assertTrue(footer.isVisible && bounds.height >= 70)
            assertTrue(bounds.y + bounds.height <= panel.height)
            assertEquals(11, command.font.size)

            val image = BufferedImage(panel.width, panel.height, BufferedImage.TYPE_INT_ARGB)
            image.createGraphics().let { it.color = java.awt.Color.WHITE; it.fillRect(0, 0, image.width, image.height); panel.paint(it); it.dispose() }
            val directory = Files.createDirectories(Path.of("build/reports/ui"))
            ImageIO.write(image, "png", directory.resolve("stack-operation-dialog.png").toFile())
        }
    }
}
