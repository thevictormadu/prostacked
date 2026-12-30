package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Container
import javax.swing.SwingUtilities
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import javax.swing.JButton

class StackComposerLayoutTest {
    @Test fun `add layer command is visible before selection and updates after choosing a branch`() {
        SwingUtilities.invokeAndWait {
            val panel = StackComposerPanel(listOf("main", "one", "two"), "main", addingLayers = true)
            fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap {
                listOf(it) + if (it is Container) descendants(it) else emptyList()
            }
            val command = descendants(panel).filterIsInstance<DialogCommandText>().single()
            assertEquals("$ gh stack add <branch>", command.text)
            panel.addChoice("one")
            assertEquals("$ gh stack add one", command.text)
            var label = ""
            panel.onPlanChanged = { label = addLayersLabel(panel.plan.size) }
            panel.addChoice("two"); panel.addChoice("three")
            assertEquals("", panel.error.text)
            assertEquals("Add 3 layers", label)
            assertEquals("$ gh stack add one\n$ gh stack add two\n$ gh stack add three", command.text)
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            panel.setSize(panel.preferredSize); repeat(3) { layout(panel) }
            val footer = SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane::class.java, command)
            val bounds = SwingUtilities.convertRectangle(footer.parent, footer.bounds, panel)
            assertTrue(footer.isVisible && bounds.height >= 36)
            assertTrue(bounds.y + bounds.height <= panel.height)
        }
    }

    @Test fun `preview places base last while reorder preserves executable dependency order`() {
        SwingUtilities.invokeAndWait {
            val panel = StackComposerPanel(listOf("main", "one", "two"), "main")
            panel.addChoice("one"); panel.addChoice("two")
            fun rows() = (0 until panel.layers.model.size).map { panel.layers.model.getElementAt(it) }
            assertEquals(listOf("two", "one", "main"), rows())
            assertEquals(listOf("one", "two"), panel.plan)
            fun buttons(c: Container): List<JButton> = c.components.flatMap {
                listOfNotNull(it as? JButton) + if (it is Container) buttons(it) else emptyList()
            }
            panel.layers.setSelectedValue("one", false)
            buttons(panel).single { it.accessibleContext.accessibleName == "Move up" }.doClick()
            assertEquals(listOf("one", "two", "main"), rows())
            assertEquals(listOf("two", "one"), panel.plan)
            panel.layers.setSelectedValue("main", false)
            assertTrue(buttons(panel).single { it.text == "Remove" }.isEnabled.not())
        }
    }

    @Test fun `stack form keeps base and layers across tab changes and narrow layouts`() {
        SwingUtilities.invokeAndWait {
            val form = StackComposerPanel(listOf("main", "release", "one", "two"), "main")
            val tabs = javax.swing.JTabbedPane()
            tabs.addTab("New Stack", form)
            tabs.addTab("ProStacked", javax.swing.JPanel())
            assertEquals(false, form.hasUnsavedChanges())
            form.search.text = "feature/new"
            assertTrue(form.hasUnsavedChanges())
            form.search.text = ""
            form.base.selectedItem = "release"
            assertTrue(form.hasUnsavedChanges())
            form.addChoice("two")
            form.addChoice("one")
            tabs.selectedIndex = 1
            tabs.selectedIndex = 0
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            for (width in listOf(400, 660)) {
                form.setSize(width, 720)
                repeat(3) { layout(form) }
                fun bounds(c: Container) = SwingUtilities.convertRectangle(c.parent, c.bounds, form)
                val available = bounds(form.available)
                val preview = bounds(form.layers)
                assertTrue(available.height > 0 && preview.height > 0)
                if (width == 400) assertTrue(preview.y > available.y)
                else assertTrue(preview.x > available.x)
                assertEquals("release", form.baseBranch)
                assertEquals(listOf("two", "one"), form.plan)
            }
        }
    }

    @Test fun `a base that is already in a stack is explained until another base is chosen`() {
        SwingUtilities.invokeAndWait {
            val branches = listOf("main", "a1", "a2", "b1")
            val panel = StackComposerPanel(branches, "main", excluded = setOf("a1", "a2"))
            assertEquals(null, panel.baseProblem()); assertEquals("", panel.error.text)
            var updates = 0
            panel.onPlanChanged = { updates++ }
            panel.base.selectedItem = "a2"
            assertTrue(updates > 0, "The Create button must be refreshed")
            assertTrue("a2 is already in a stack" in panel.error.text && "Add layer" in panel.error.text)
            panel.addChoice("b1")
            assertTrue("a2 is already in a stack" in panel.error.text, "Adding a layer must not hide the problem")
            assertEquals(panel.baseProblem(), panel.validationError())
            panel.base.selectedItem = "main"
            assertEquals("", panel.error.text); assertEquals(null, panel.validationError())
            assertTrue(panel.baseProblem(setOf("main")) != null, "A stack found later is still caught on submit")
            val adding = StackComposerPanel(branches, "a2", excluded = setOf("a1", "a2"), addingLayers = true)
            adding.addChoice("b1")
            assertEquals(null, adding.validationError()); assertEquals("", adding.error.text)
        }
    }

    @Test fun `long branch names shorten in the middle instead of scrolling sideways`() {
        SwingUtilities.invokeAndWait {
            val names = (1..5).map { "feature/AB-1234-collect-customer-orders-and-invoices-in-warehouse-stack-$it-part" }
            val panel = StackComposerPanel(listOf("main") + names, "main", addingLayers = true)
            names.take(2).forEach(panel::addChoice)
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            panel.setSize(580, 480); repeat(3) { layout(panel) }
            assertEquals(panel.available.parent.width, panel.available.width)
            val metrics = panel.available.getFontMetrics(panel.available.font)
            val short = names.map { middleEllipsis(it, metrics, 200) }
            assertEquals(5, short.toSet().size)
            short.forEach { assertTrue(metrics.stringWidth(it) <= 200 && it.startsWith("feature") && it.endsWith("-part")) }
            assertEquals("main", middleEllipsis("main", metrics, 200))
            val image = java.awt.image.BufferedImage(panel.width * 2, panel.height * 2, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics().apply { scale(2.0, 2.0); panel.paint(this) }
            // Swing lays out nested cells only on a live screen, so place the preview rows by hand.
            val origin = SwingUtilities.convertPoint(panel.layers, 0, 0, panel)
            var y = origin.y
            for (index in 0 until panel.layers.model.size) {
                val name = panel.layers.model.getElementAt(index)
                val cell = panel.layers.cellRenderer.getListCellRendererComponent(panel.layers, name, index, false, false) as Container
                cell.setSize(panel.layers.width, cell.preferredSize.height); layout(cell)
                fun labels(c: Container): List<javax.swing.JLabel> = c.components.flatMap { listOfNotNull(it as? javax.swing.JLabel) + if (it is Container) labels(it) else emptyList() }
                val label = labels(cell).first { it.accessibleContext.accessibleName == name }
                assertTrue(label.width >= label.preferredSize.width, "$name must not be cut again by the label")
                if (name in names) assertTrue('…' in label.text && label.text.endsWith("-part"))
                val row = graphics.create(origin.x, y, cell.width, cell.height)
                cell.paint(row); row.dispose()
                y += cell.height
            }
            graphics.dispose()
            val path = java.nio.file.Path.of("build/reports/ui/add-layers.png")
            java.nio.file.Files.createDirectories(path.parent); javax.imageio.ImageIO.write(image, "png", path.toFile())
        }
    }

    @Test fun `long branch names cannot wrap the base selector under search`() {
        SwingUtilities.invokeAndWait {
            val panel = StackComposerPanel(listOf("main", "feature/" + "long-branch-name-".repeat(12)), "main")
            fun layout(container: Container) {
                container.doLayout()
                container.components.filterIsInstance<Container>().forEach(::layout)
            }
            for (width in listOf(400, 620)) {
                panel.setSize(width, 400); layout(panel)
                val base = SwingUtilities.convertRectangle(panel.base.parent, panel.base.bounds, panel)
                val search = SwingUtilities.convertRectangle(panel.search.parent, panel.search.bounds, panel)
                assertTrue(base.height >= panel.base.preferredSize.height)
                assertTrue(base.y + base.height < search.y)
                assertTrue(base.x + base.width <= panel.width)
            }
        }
    }
}
