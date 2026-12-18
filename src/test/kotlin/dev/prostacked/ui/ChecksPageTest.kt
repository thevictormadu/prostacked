package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import dev.prostacked.core.CheckResult
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.image.BufferedImage
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import org.junit.jupiter.api.Test
import kotlin.test.*

class ChecksPageTest {
    @Test fun `conflicts appear alongside passing checks and clear independently`() {
        SwingUtilities.invokeAndWait {
            val checks = listOf(CheckResult("build", "completed", "success", ""))
            for (conflict in listOf(true, false)) {
                val page = checksPage(351, checks, {}, {}, hasConflicts = conflict)
                val labels = descendants(page).filterIsInstance<JLabel>().map { it.text }.toList()
                assertContains(labels, "All reported checks passed")
                assertEquals(conflict, "Merge conflicts prevent merging" in labels)
            }
        }
    }

    @Test fun `check links keep separate job destinations and unavailable logs are disabled`() {
        SwingUtilities.invokeAndWait {
            val checks = listOf(
                CheckResult("build", "completed", "success", "https://github.com/acme/app/actions/runs/10/job/12"),
                CheckResult("build", "completed", "failure", "https://github.com/acme/app/actions/runs/11/job/13"),
                CheckResult("deploy", "queued", "", "https://ci.example.com/build/42"),
                CheckResult("coverage", "completed", "skipped", ""),
            )
            val opened = mutableListOf<CheckResult>(); val logs = mutableListOf<CheckResult>()
            val page = checksPage(3, checks, opened::add, logs::add)
            descendants(page).filterIsInstance<ActionLink>().filter { it.text == "Open in browser" }.forEach { it.doClick() }
            assertEquals(listOf(checks[1], checks[2], checks[0]), opened)
            descendants(page).filterIsInstance<ActionLink>().filter { it.text == "View log" }.forEach { it.doClick() }
            assertEquals(listOf(checks[1], checks[0]), logs)
            assertEquals("Run #11 · Job #13", checkSource(checks[1]))
            assertEquals("Skipped", checkStatusLabel(checks[3]))
            assertEquals("Pending", checkStatusLabel(checks[2]))
        }
    }

    @Test fun `checks page fits narrow and wide viewports with status and actions visible`() {
        SwingUtilities.invokeAndWait {
            val oldDark = !JBColor.isBright()
            val colors = mapOf("Panel.background" to Color(0x191A1C), "Label.foreground" to Color(0xDFE1E5))
            val saved = colors.mapValues { UIManager.get(it.key) }
            try {
                JBColor.setDark(true); colors.forEach { (key, value) -> UIManager.put(key, value) }
                for (width in listOf(440, 900)) {
                    val checks = listOf(
                        CheckResult("fixture-tests", "completed", "failure", "https://github.com/acme/app/actions/runs/305/job/807", "**Assertion failed:** expected `2000`, received `20`."),
                        CheckResult("build", "completed", "failure", "https://github.com/acme/app/actions/runs/305/job/808"),
                        CheckResult("Integration tests with a longer descriptive name", "in_progress", "", "https://github.com/acme/app/actions/runs/305/job/809"),
                        CheckResult("Lint", "completed", "success", "https://github.com/acme/app/actions/runs/305/job/810"),
                        CheckResult("Deploy preview", "completed", "skipped", ""),
                    )
                    val page = checksPage(3, checks, {}, {}) as JScrollPane
                    page.setSize(width, 650)
                    fun layout(root: Container) { root.doLayout(); root.components.filterIsInstance<Container>().forEach(::layout) }
                    repeat(3) { layout(page) }
                    val body = page.viewport.view as JPanel
                    body.setSize(page.viewport.extentSize.width, body.preferredSize.height.coerceAtLeast(page.viewport.extentSize.height))
                    repeat(3) { layout(body) }
                    val image = BufferedImage(width, 650, BufferedImage.TYPE_INT_RGB)
                    image.createGraphics().let { graphics -> page.paint(graphics); graphics.dispose() }
                    ImageIO.write(image, "png", Path.of("/tmp/prostacked-checks-$width.png").toFile())
                    assertFalse(page.horizontalScrollBar.isVisible)
                    // Native ActionLink hides disabled actions; check the controls that are actually displayed.
                    for (link in descendants(body).filterIsInstance<ActionLink>().filter { it.isVisible }) {
                        val bounds = SwingUtilities.convertRectangle(link.parent, link.bounds, body)
                        assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= body.width, "${link.text} clipped at $width")
                        assertTrue(link.width > 0, "${link.text}: ${link.bounds}, parent ${link.parent.bounds}, preferred ${link.preferredSize}")
                    }
                }
            } finally {
                saved.forEach { (key, value) -> UIManager.put(key, value) }; JBColor.setDark(oldDark)
            }
        }
    }

    @Test fun `long check output is collapsed until requested and the tab title is not repeated`() {
        SwingUtilities.invokeAndWait {
            val check = CheckResult("tests", "completed", "failure", "https://github.com/acme/app/actions/runs/1/job/2", "**Assertion failed**")
            val page = checksPage(7, listOf(check, CheckResult("lint", "completed", "success", "")), {}, {})
            val all = descendants(page)
            assertFalse(all.filterIsInstance<JLabel>().any { it.text == "Checks" || it.text == "Pull request #7" })
            val output = all.filterIsInstance<JEditorPane>().single()
            assertFalse(output.isVisible)
            val toggle = all.filterIsInstance<ActionLink>().single { it.text == "Show details" }
            toggle.doClick(); assertTrue(output.isVisible); assertEquals("Hide details", toggle.text)
            assertTrue(all.filterIsInstance<JLabel>().any { it.text == "Failed · Run #1 · Job #2" })
            // The URL-less check offers no actions rather than disabled ones.
            assertEquals(2, all.filterIsInstance<ActionLink>().count { it.isVisible && it !== toggle })
        }
    }

    private fun descendants(root: Container): List<Component> = root.components.flatMap {
        listOf(it) + if (it is Container) descendants(it) else emptyList()
    }
}
