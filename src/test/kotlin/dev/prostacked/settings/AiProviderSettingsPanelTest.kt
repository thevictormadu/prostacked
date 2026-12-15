package dev.prostacked.settings

import com.intellij.openapi.util.IconLoader
import dev.prostacked.core.*
import java.awt.GraphicsEnvironment
import org.junit.jupiter.api.Test
import java.awt.Container
import javax.swing.*
import kotlin.test.*

class AiProviderSettingsPanelTest {
    @Test fun `provider switching and reset preserve distinct executable and model settings`() {
        SwingUtilities.invokeAndWait {
            val panel = AiProviderSettingsPanel()
            // The platform disables SVG loading by default on a headless test runner.
            val headless = GraphicsEnvironment.isHeadless()
            if (headless) IconLoader.activate()
            try {
                for (provider in AiProvider.entries) {
                    for (index in listOf(-1, 0)) {
                        val label = panel.selector.renderer.getListCellRendererComponent(JList<AiProvider>(), provider, index, false, false) as JLabel
                        assertEquals(provider.label, label.text)
                        assertEquals(16, label.icon?.iconWidth, "Icon width for $provider at index $index")
                    }
                }
            } finally {
                if (headless) IconLoader.deactivate()
            }
            panel.load(ToolSettingsState(copilotPath = "/tools/copilot", copilot = CopilotOptions(model = "copilot-model")))
            panel.select(AiProvider.CODEX)
            panel.inputs.getValue(AiProvider.CODEX).executable.text = "/tools/codex"
            panel.inputs.getValue(AiProvider.CODEX).model.text = "codex-model"
            panel.select(AiProvider.COPILOT)
            assertEquals("copilot-model", panel.inputs.getValue(AiProvider.COPILOT).model.text)
            panel.select(AiProvider.CODEX)
            val saved = panel.settings()
            assertEquals(AiProvider.CODEX, saved.provider)
            assertEquals("codex-model", saved.options().model)
            assertEquals("/tools/copilot", saved.overrides()["copilot"])
            assertEquals("/tools/codex", saved.overrides()["codex"])
            panel.load(ToolSettingsState())
            assertEquals(AiProvider.COPILOT, panel.provider)
            assertTrue(panel.inputs.values.all { it.executable.text.isEmpty() && it.model.text.isEmpty() })
        }
    }
    @Test fun `stacked labels and input fields fit a narrow settings viewport`() {
        SwingUtilities.invokeAndWait {
            val field = JTextField("/very/long/installation/location/that/should/scroll/inside/the/field")
            val providerPanel = AiProviderSettingsPanel()
            val form = SettingsForm().apply {
                row("AI CLI executable", field)
                note("A long explanatory note ".repeat(20))
                row("AI provider", providerPanel)
                finish()
            }
            val pane = JScrollPane(form)
            pane.setSize(360, 600)
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            repeat(4) { layout(pane) }
            assertEquals(pane.viewport.width, form.width)
            assertTrue(field.x >= 0 && field.x + field.width <= form.width)
            val label = (form.components.first() as Container).components.filterIsInstance<JLabel>().first()
            val labelBounds = SwingUtilities.convertRectangle(label.parent, label.bounds, form)
            val fieldBounds = SwingUtilities.convertRectangle(field.parent, field.bounds, form)
            assertTrue(labelBounds.y + labelBounds.height <= fieldBounds.y)
            assertTrue(field.width > 250, "field=${field.bounds}, form=${form.bounds}, viewport=${pane.viewport.bounds}, preferred=${form.preferredSize}")
            for (input in listOf(providerPanel.inputs.getValue(AiProvider.COPILOT).executable, providerPanel.inputs.getValue(AiProvider.COPILOT).model)) {
                val bounds = SwingUtilities.convertRectangle(input.parent, input.bounds, form)
                assertTrue(bounds.width > 250 && bounds.maxX <= form.width, "Input clipped: $bounds in ${form.bounds}")
            }
        }
    }
}
