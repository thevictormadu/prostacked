package dev.prostacked.ui

import com.intellij.ui.JBColor
import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.*
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class StackActionPanelsTest {
    private val repo = Repository(Path.of("/tmp/demo"), "acme", "app")
    private val stack = PrStack(4, "main", listOf(StackLayer("demo/live-catalog", 1, "open", "Add product catalog and passing fixture tests"),
        StackLayer("demo/live-pricing", 2, "open", "Calculate pricing with validation"), StackLayer("demo/live-checkout", null, "local", "Add checkout with retry protection")))
    private val details = StackDetails(stack, stack.layers.mapIndexed { i, layer -> StackLayerDetails(layer, if (i == 2) null else i == 0) }, "demo/live-pricing")
    @Test fun `push selection preserves current readiness and bulk controls preview exact state commands`() {
        SwingUtilities.invokeAndWait {
            val panel = StackPushPanel(repo, details)
            assertEquals(mapOf("demo/live-catalog" to false, "demo/live-pricing" to true, "demo/live-checkout" to false), panel.readiness)
            assertNull(panel.validationError())
            panel.allReady.doClick()
            assertTrue(panel.readiness.values.all { it }); assertTrue(panel.commands.text.contains("gh pr ready 1 --repo acme/app"))
            assertTrue(panel.commands.text.contains("using its new PR number"))
            panel.allDrafts.doClick()
            assertTrue(panel.readiness.values.none { it }); assertTrue(panel.commands.text.contains("gh pr ready 2 --repo acme/app --undo"))
            render(panel, "push-stack", 540, 390)
        }
    }
    @Test fun `unknown PR status blocks publication`() {
        SwingUtilities.invokeAndWait {
            val panel = StackPushPanel(repo, details.copy(layers = details.layers.map { it.copy(draft = null) }))
            assertNotNull(panel.validationError()); assertFalse(panel.readyControls.getValue("demo/live-catalog").isEnabled)
        }
    }
    @Test fun `unstack defaults retain branches and PRs and preview only selected actions`() {
        SwingUtilities.invokeAndWait {
            val heads = stack.layers.associate { it.branch to "abcdef" }
            val preview = StackRemovalPreview(stack, "demo/live-pricing", heads, heads,
                listOf(StackRemovalPull("demo/live-catalog", 1, "a"), StackRemovalPull("demo/live-pricing", 2, "b")))
            val panel = StackUnstackPanel(repo, preview)
            assertEquals(StackRemovalOptions(), panel.options)
            assertEquals("$ gh stack unstack", panel.commands.text)
            panel.github.doClick(); assertTrue(panel.commands.text.endsWith("--local"))
            panel.closePulls.doClick(); panel.comment.text = "Closing this work"
            panel.deleteLocal.doClick(); panel.deleteRemote.doClick()
            assertTrue(panel.checkoutNote.isVisible); assertTrue(panel.commands.text.contains("--comment 'Closing this work'"))
            assertTrue(panel.commands.text.indexOf("git switch -- main") < panel.commands.text.indexOf("git branch -D"))
            assertTrue(panel.commands.text.contains("--force-with-lease"))
            render(panel, "unstack", 540, 540)
        }
    }
    private fun render(panel: JPanel, name: String, width: Int, height: Int) {
        val dark = !JBColor.isBright()
        try {
            JBColor.setDark(true)
            fun theme(c: Component) {
                c.background = Color(0x1E1F22); c.foreground = Color(0xDADCE0)
                if (c is Container) c.components.forEach(::theme)
            }
            theme(panel); panel.setSize(width, height)
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            layout(panel)
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB); val g = image.createGraphics(); panel.paint(g); g.dispose()
            val path = Path.of("build/reports/ui/$name.png"); Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
        } finally { JBColor.setDark(dark) }
    }
}
