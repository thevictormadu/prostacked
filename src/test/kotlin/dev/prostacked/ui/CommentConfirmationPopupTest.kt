package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Component
import java.awt.Container
import java.awt.event.ActionEvent
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

internal class TestCommentConfirmation {
    var panel: CommentConfirmationPanel? = null
    val show: CommentConfirmation = { _, title, message, caption, confirmed ->
        panel = CommentConfirmationPanel(title, message, caption, { panel = null }, { panel = null; confirmed() })
    }
    fun click(caption: String) = descendants(requireNotNull(panel)).filterIsInstance<JButton>().single { it.text == caption }.doClick()
    fun text() = descendants(requireNotNull(panel)).filterIsInstance<JTextArea>().joinToString { it.text }
    private fun descendants(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
}

class CommentConfirmationPopupTest {
    @Test fun `confirmation is single use and Escape cancels without confirming`() {
        SwingUtilities.invokeAndWait {
            var accepted = 0; var cancelled = 0
            val panel = CommentConfirmationPanel("Delete Comment", "Delete this published comment from GitHub? This cannot be undone.", "Delete", { cancelled++ }, { accepted++ })
            panel.actionMap.get("cancelConfirmation").actionPerformed(ActionEvent(panel, 0, "escape"))
            assertEquals(1, cancelled); assertEquals(0, accepted)
            panel.actionMap.get("cancelConfirmation").actionPerformed(ActionEvent(panel, 0, "escape"))
            assertEquals(1, cancelled)
            val harness = TestCommentConfirmation()
            harness.show(JPanel(), "Delete Comment", "Are you sure you want to delete this comment?", "Delete") { accepted++ }
            val popup = requireNotNull(harness.panel)
            popup.setSize(popup.preferredSize)
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            repeat(2) { layout(popup) }
            val image = BufferedImage(popup.width, popup.height, BufferedImage.TYPE_INT_ARGB)
            val graphics = image.createGraphics(); popup.paint(graphics); graphics.dispose()
            val output = Path.of("build/reports/ui/comment-confirmation-popup.png"); Files.createDirectories(output.parent); ImageIO.write(image, "png", output.toFile())
            harness.click("Delete"); assertEquals(1, accepted); assertNull(harness.panel)
        }
    }
}
