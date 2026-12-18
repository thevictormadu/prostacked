package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Component
import java.awt.Container
import java.nio.file.Path
import javax.swing.*
import kotlin.test.*

class PrOpeningPanelTest {
    @Test fun `loading page identifies the PR and switches from cancel to retry on failure`() {
        SwingUtilities.invokeAndWait {
            var cancelled = false; var retried = false
            val view = PrOpeningPanel({}, { cancelled = true }, { retried = true })
            val pr = DemoData.state(Path.of("/tmp/demo")).pulls.first()
            view.update(pr, true, "Loading files, comments, checks and activity…")
            val progress = children(view).filterIsInstance<JLabel>().single { it.text == "Loading pull request…" }
            assertNotNull(progress.icon)
            val cancel = children(view).filterIsInstance<JButton>().single { it.text == "Cancel" }
            val retry = children(view).filterIsInstance<JButton>().single { it.text == "Retry" }
            assertTrue(cancel.isVisible); assertFalse(retry.isVisible)
            cancel.doClick(); assertTrue(cancelled)
            view.update(pr, false, "Connection failed")
            assertFalse(cancel.isVisible); assertTrue(retry.isVisible)
            retry.doClick(); assertTrue(retried)
            assertTrue(children(view).filterIsInstance<JTextPane>().any { it.text == "Connection failed" })
            view.update(pr, true, "Loading files, comments, checks and activity…")
            view.setSize(520, 260)
            fun layout(container: Container) { container.doLayout(); container.components.filterIsInstance<Container>().forEach(::layout) }
            layout(view)
            val image = java.awt.image.BufferedImage(520, 260, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics(); view.paint(graphics); graphics.dispose()
            val path = Path.of("build/reports/ui/pr-opening.png"); java.nio.file.Files.createDirectories(path.parent)
            javax.imageio.ImageIO.write(image, "png", path.toFile())
        }
    }
    @Test fun `new PR stays in progress through discovery and comparison and offers retry on failure`() {
        SwingUtilities.invokeAndWait {
            var cancelled = false
            var retried = false
            val view = PrOpeningPanel({}, { cancelled = true }, { retried = true })
            view.preparingCreation()
            val labels = children(view).filterIsInstance<JLabel>()
            val progress = labels.single { it.text == "Preparing pull request…" }
            val buttons = children(view).filterIsInstance<JButton>()
            val cancel = buttons.single { it.text == "Cancel" }
            val retry = buttons.single { it.text == "Retry" }
            assertNotNull(progress.icon)
            assertTrue(labels.any { it.text == "New Pull Request" })
            assertTrue(cancel.isVisible)
            assertFalse(retry.isVisible)
            view.preparingCreation("main", "feature")
            assertTrue(labels.any { it.isVisible && it.text == "feature → main" })
            assertEquals("Preparing pull request…", progress.text)
            assertNotNull(progress.icon)
            cancel.doClick()
            assertTrue(cancelled)
            view.preparingCreation(error = "Connection failed")
            assertFalse(cancel.isVisible)
            assertTrue(retry.isVisible)
            assertTrue(children(view).filterIsInstance<JTextPane>().any { it.text == "Connection failed" })
            retry.doClick()
            assertTrue(retried)
            view.preparingCreation()
            assertFalse(labels.any { it.isVisible && it.text == "feature → main" })
            assertTrue(cancel.isVisible)
        }
    }

    private fun children(root: Container): List<Component> = root.components.flatMap { listOf(it) + if (it is Container) children(it) else emptyList() }
}
