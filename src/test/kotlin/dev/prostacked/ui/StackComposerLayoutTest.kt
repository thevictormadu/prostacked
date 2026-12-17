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
            val panel = StackComposerPanel(listOf("main", "one"), "main", singleLayer = true)
            fun descendants(c: Container): List<java.awt.Component> = c.components.flatMap {
                listOf(it) + if (it is Container) descendants(it) else emptyList()
            }
            val command = descendants(panel).filterIsInstance<DialogCommandText>().single()
            assertEquals("$ gh stack add <branch>", command.text)
            panel.addChoice("one")
            assertEquals("$ gh stack add one", command.text)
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
