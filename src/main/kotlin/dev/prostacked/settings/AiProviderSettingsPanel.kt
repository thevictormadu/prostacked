package dev.prostacked.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.CardLayout
import javax.swing.*

internal class AiProviderSettingsPanel : JPanel(BorderLayout()) {
    internal class Inputs(provider: AiProvider) {
        val executable = executableField()
        val model = dev.prostacked.ui.ReviewModelPicker(provider, ProcessRunner { ProStackedToolSettings.get().state.overrides() })
        val timeout = JBIntSpinner(15, 1, 60)
        val findings = JBIntSpinner(20, 1, 100)
        val files = JBIntSpinner(40, 1, 100)
        val characters = JBIntSpinner(30000, 1000, 50000, 1000)
        fun options() = CopilotOptions(model.text.trim(), timeout.int(), findings.int(), files.int(), characters.int())
        fun load(path: String, value: CopilotOptions) {
            executable.text = path; model.text = value.model; timeout.number = value.timeoutMinutes
            findings.number = value.maxFindings; files.number = value.maxFiles; characters.number = value.maxFileCharacters
        }
    }
    val inputs = AiProvider.entries.associateWith { Inputs(it) }
    private val cards = JPanel(CardLayout())
    val selector = ComboBox(AiProvider.entries.toTypedArray()).apply {
        renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean) =
                super.getListCellRendererComponent(list, (value as? AiProvider)?.label.orEmpty(), index, selected, focus).apply {
                    (this as JLabel).icon = (value as? AiProvider)?.let(dev.prostacked.ui.AiProviderBranding::icon)
                    iconTextGap = JBUI.scale(6)
                }
        }
        accessibleContext.accessibleName = "AI provider"
    }
    var provider = AiProvider.COPILOT; private set
    init {
        selector.addActionListener { select(selector.selectedItem as AiProvider) }
        add(panel { row("Provider:") { cell(selector) } }, BorderLayout.NORTH)
        AiProvider.entries.forEach { value ->
            val fields = inputs.getValue(value)
            cards.add(panel {
                row("Executable:") { cell(fields.executable).align(AlignX.FILL)
                    .comment("${value.label}: leave blank to discover <code>${value.executable}</code>. Enter an executable path, without quotes or command arguments. Sign in with <code>${value.executable} login</code> in a terminal.") }
                row("Model:") { cell(fields.model).align(AlignX.FILL) }
                row("Timeout per request (minutes):") { cell(fields.timeout) }
                row("Maximum findings per review:") { cell(fields.findings) }
                row("Maximum files per review batch:") { cell(fields.files) }
                row("Target source characters per batch:") { cell(fields.characters) }
            }, value.name)
        }
        add(cards)
        select(AiProvider.COPILOT)
    }
    fun select(value: AiProvider) {
        provider = value
        if (selector.selectedItem != value) selector.selectedItem = value
        (cards.layout as CardLayout).show(cards, value.name)
        revalidate(); repaint()
    }
    fun load(state: ToolSettingsState) {
        inputs.getValue(AiProvider.COPILOT).load(state.copilotPath, state.copilot)
        inputs.getValue(AiProvider.CODEX).load(state.codexPath, state.codex)
        select(state.provider)
    }
    fun settings() = ToolSettingsState(copilotPath = inputs.getValue(AiProvider.COPILOT).executable.text.trim(),
        copilot = inputs.getValue(AiProvider.COPILOT).options(), provider = provider,
        codexPath = inputs.getValue(AiProvider.CODEX).executable.text.trim(), codex = inputs.getValue(AiProvider.CODEX).options())
    companion object {
        private fun JBIntSpinner.int(): Int { commitEdit(); return number }
    }
}
