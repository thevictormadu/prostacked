package dev.prostacked.ui

import dev.prostacked.core.PullRequest
import org.junit.jupiter.api.Test
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Font
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.*

class PullRequestCellRendererTest {
    @Test fun `first paint initializes accessibility and renders rows without aborting repaint`() {
        SwingUtilities.invokeAndWait {
            val renderer = PullRequestCellRenderer()
            val list = JList<PullRequest>().apply {
                font = Font(Font.DIALOG, Font.PLAIN, 13)
                background = Color(0x1E1F22); foreground = Color(0xDADCE0)
                selectionBackground = Color(0x2D4B76); selectionForeground = Color.WHITE
            }
            val image = BufferedImage(520, 52 * 4, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            listOf("open", "draft", "merged", "closed").forEachIndexed { index, state ->
                val pr = PullRequest(142 + index, "Preserve sign-in sessions when the application restarts", "", "alex", "auth", "main", "head", "base",
                    if (state == "draft") "open" else state, state == "draft", "", "", "acme/app",
                    createdAt = "2026-12-10T10:00:00Z", commentCount = 4)
                val cell = renderer.getListCellRendererComponent(list, pr, index, index == 1, false) as JPanel
                assertTrue(cell.accessibleContext.accessibleName.contains("4 total PR comments"))
                cell.setSize(520, 52)
                layoutTree(cell)
                val labels = descendants(cell).filterIsInstance<JLabel>()
                assertTrue(labels.any { it.text == state.uppercase() })
                assertTrue(labels.any { it.text?.startsWith("#${pr.number}") == true })
                val title = labels.single { it.text == pr.title }
                assertTrue(title.width > 0)
                val rowGraphics = graphics.create(0, index * 52, 520, 52)
                cell.paint(rowGraphics)
                rowGraphics.dispose()
            }
            graphics.dispose()
            val output = Path.of("build/reports/ui/pr-rows.png")
            Files.createDirectories(output.parent)
            ImageIO.write(image, "png", output.toFile())
        }
    }
    private fun layoutTree(component: Container) {
        component.doLayout()
        component.components.filterIsInstance<Container>().forEach(::layoutTree)
    }
    private fun descendants(component: Container): List<Component> = component.components.flatMap {
        listOf(it) + if (it is Container) descendants(it) else emptyList()
    }
}
