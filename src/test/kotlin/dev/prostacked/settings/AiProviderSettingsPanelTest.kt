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
            assertEquals("codex-model", saved.options(AiProvider.CODEX).model)
            assertEquals("/tools/copilot", saved.overrides()["copilot"])
            assertEquals("/tools/codex", saved.overrides()["codex"])
            panel.load(ToolSettingsState())
            assertNull(panel.provider)
            assertEquals(AiProviderSettingsPanel.NONE, panel.selector.selectedItem)
            assertNull(panel.settings().provider)
            assertTrue(panel.inputs.values.all { it.executable.text.isEmpty() && it.model.text.isEmpty() })
        }
    }
    @Test fun `AI is off until a provider is explicitly chosen`() {
        assertNull(ToolSettingsState().provider)
        SwingUtilities.invokeAndWait {
            val panel = AiProviderSettingsPanel()
            assertNull(panel.provider)
            val none = panel.selector.renderer.getListCellRendererComponent(JList<Any>(), AiProviderSettingsPanel.NONE, 0, false, false) as JLabel
            assertEquals("None", none.text); assertNull(none.icon)
            fun shown(text: String) = generateSequence(listOf<java.awt.Component>(panel)) { level ->
                level.filterIsInstance<Container>().flatMap { it.components.toList() }.takeIf { it.isNotEmpty() }
            }.flatten().any { it.isVisible && (it as? JComponent)?.let { c -> (c as? JLabel)?.text ?: (c as? javax.swing.text.JTextComponent)?.text }.orEmpty().contains(text) }
            assertTrue(shown("AI features are off"))
            assertFalse(panel.inputs.getValue(AiProvider.COPILOT).executable.isVisible)
            panel.selector.selectedItem = AiProvider.CLAUDE
            assertEquals(AiProvider.CLAUDE, panel.provider)
            assertTrue(panel.inputs.getValue(AiProvider.CLAUDE).executable.isVisible)
            assertFalse(shown("AI features are off"))
        }
    }
    @Test fun `reload link shows progress while models load`() {
        SwingUtilities.invokeAndWait {
            val fields = AiProviderSettingsPanel().inputs.getValue(AiProvider.CODEX)
            assertEquals("Reload", fields.reload.text); assertTrue(fields.reload.isEnabled)
            fields.model.loadingChanged(true)
            assertEquals("Loading…", fields.reload.text); assertFalse(fields.reload.isEnabled)
            fields.model.loadingChanged(false)
            assertEquals("Reload", fields.reload.text); assertTrue(fields.reload.isEnabled)
        }
    }
    @Test fun `provider inputs fit a narrow settings viewport`() {
        SwingUtilities.invokeAndWait {
            val providerPanel = AiProviderSettingsPanel().apply { select(AiProvider.COPILOT) }
            val pane = JScrollPane(providerPanel, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
            pane.setSize(480, 600)
            fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
            repeat(4) { layout(pane) }
            for (input in listOf(providerPanel.inputs.getValue(AiProvider.COPILOT).executable, providerPanel.inputs.getValue(AiProvider.COPILOT).model)) {
                val bounds = SwingUtilities.convertRectangle(input.parent, input.bounds, providerPanel)
                assertTrue(bounds.width > 150 && bounds.maxX <= providerPanel.width, "Input clipped: $bounds in ${providerPanel.bounds}")
            }
        }
    }
}
