package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Container
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlin.test.*

class AiSummaryPanelTest {
    @Test fun `findings wrap long paths and code within the viewport at narrow widths`() {
        SwingUtilities.invokeAndWait {
            val text = "1. sports-fixture-adapter/helm/customResources/allow-cluster-cidr.yaml:1 · " +
                "This template reads `${"configuration.".repeat(12)}enableInitContainer` but no value is supplied. " +
                "The condition is always false. ".repeat(12)
            val panel = aiSummaryPanel("acme/app · PR #76", listOf("Findings (1)" to text), "Private draft findings.")
            fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            for (width in listOf(580, 440)) {
                panel.setSize(width, 500)
                repeat(6) { layout(panel) }
                val pane = descendants(panel).filterIsInstance<javax.swing.JEditorPane>().single()
                val viewport = descendants(panel).filterIsInstance<javax.swing.JViewport>().single()
                assertTrue(pane.width <= viewport.width, "Markdown exceeds viewport: ${pane.width} > ${viewport.width}")
                for (offset in 0 until pane.document.length) {
                    val bounds = pane.modelToView2D(offset) ?: continue
                    assertTrue(bounds.maxX <= pane.width + 1, "Character $offset clips at ${bounds.maxX} in width ${pane.width}")
                }
                val image = BufferedImage(width, panel.height, BufferedImage.TYPE_INT_ARGB)
                image.createGraphics().let { panel.paint(it); it.dispose() }
                val path = Path.of("build/reports/ui/findings-wrap-$width.png")
                Files.createDirectories(path.parent); ImageIO.write(image, "png", path.toFile())
            }
        }
    }
    private fun followUpChecks(): List<FindingCheck> {
        val anchor = LineAnchor("abc", "src/Pricing.kt", DiffSide.RIGHT, 8, 8)
        val thread = ReviewThread("t", anchor.path, 8, 8, DiffSide.RIGHT, false, false, listOf(ReviewComment(1, "n", "me", "The discount is subtracted as cents.", "", "")))
        return listOf(FindingCheck(EarlierFinding("1", anchor, "The discount is subtracted as cents.", EarlierState.PUBLISHED, thread), FindingStatus.ADDRESSED, "The percentage is now applied to the subtotal.", "src/Pricing.kt:9"),
            FindingCheck(EarlierFinding("2", anchor, "Negative totals are possible.", EarlierState.PRIVATE), FindingStatus.NOT_ADDRESSED, "Nothing limits the total to zero.", "src/Pricing.kt:12"))
    }
    @Test fun `open earlier findings prevent an approval recommendation and link to their conversation`() {
        SwingUtilities.invokeAndWait {
            fun all(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) all(it) else emptyList() }
            var opened = ""
            val panel = aiReviewSummaryPanel("acme/app", 12, "Overview", "Covered", emptyList(), checks = followUpChecks()) { opened = it }
            val labels = all(panel).filterIsInstance<javax.swing.JLabel>().map { it.text }
            assertTrue("Changes recommended" in labels); assertTrue("Earlier findings (1 of 2 addressed)" in labels)
            all(panel).filterIsInstance<com.intellij.ui.components.ActionLink>().single().doClick()
            assertEquals("t", opened)
            val fixed = all(aiReviewSummaryPanel("acme/app", 12, "Overview", "Covered", emptyList(), checks = followUpChecks().take(1)))
            assertTrue(fixed.filterIsInstance<javax.swing.JLabel>().any { it.text == "Approval recommended" })
        }
    }
    @Test fun `incomplete coverage never recommends approval`() {
        assertEquals("Review incomplete", reviewRecommendation(0, true))
        assertEquals("Review incomplete", reviewRecommendation(2, true))
        assertEquals("Changes recommended", reviewRecommendation(2, false))
        assertEquals("Approval recommended", reviewRecommendation(0, false))
    }
    @Test fun `summary panels stay bounded with scrollable details`() {
        SwingUtilities.invokeAndWait {
            val panels = listOf(
                "fix-summary" to fixSummaryPanel("acme/app", 12, TerminalFixSummary("completed", "Preserved **selection** in `View.cs`.\n\n- Kept existing IDs\n- Added regression coverage", listOf("src/View.cs", "tests/ViewTests.cs"), listOf("dotnet test: 12 passed"), listOf("Manual UI verification still needed."))),
                "follow-up-summary" to aiReviewSummaryPanel("acme/app", 12, "Adds discounts.", "AI reports inspecting 1/1 files changed since the last AI review.", emptyList(), checks = followUpChecks()),
                "review-summary" to aiReviewSummaryPanel("acme/app", 12, "This PR synchronizes selection state and adds regression coverage.", "AI reports inspecting 2/2 changed files.", emptyList()),
            )
            for ((name, panel) in panels) {
                fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
                assertTrue(panel.minimumSize.height <= panel.preferredSize.height, "Minimum height must not inflate the dialog before layout")
                panel.setSize(panel.preferredSize)
                repeat(4) { layout(panel) }
                assertTrue(panel.height <= 400)
                fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap { listOf(it) + if (it is Container) descendants(it) else emptyList() }
                val markdown = descendants(panel).filterIsInstance<javax.swing.JEditorPane>()
                assertTrue(markdown.isNotEmpty())
                if (name == "fix-summary") {
                    assertTrue(markdown.any { "<strong>selection</strong>" in it.text })
                    assertTrue(markdown.any { "<code>View.cs</code>" in it.text })
                }
                val image = BufferedImage(panel.width, panel.height, BufferedImage.TYPE_INT_ARGB)
                image.createGraphics().let { panel.paint(it); it.dispose() }
                val directory = Files.createDirectories(Path.of("build/reports/ui"))
                ImageIO.write(image, "png", directory.resolve("$name.png").toFile())
            }
        }
    }
}
