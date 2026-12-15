package dev.prostacked.settings

import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.CardLayout
import javax.swing.*

internal class AiProviderSettingsPanel : JPanel(BorderLayout()) {
    internal class Inputs(provider: AiProvider) {
        val executable = JBTextField()
        val model = dev.prostacked.ui.ReviewModelPicker(provider, ProcessRunner { ProStackedToolSettings.get().state.overrides() })
        val timeout = number(15, 1, 60)
        val findings = number(20, 1, 100)
        val files = number(40, 1, 100)
        val characters = number(30000, 1000, 50000)
        fun options() = CopilotOptions(model.text.trim(), timeout.int(), findings.int(), files.int(), characters.int())
        fun load(path: String, value: CopilotOptions) {
            executable.text = path; model.text = value.model; timeout.value = value.timeoutMinutes
            findings.value = value.maxFindings; files.value = value.maxFiles; characters.value = value.maxFileCharacters
        }
    }
    val inputs = AiProvider.entries.associateWith { Inputs(it) }
    private val cards = JPanel(CardLayout())
    val selector = JComboBox(AiProvider.entries.toTypedArray()).apply {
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
        add(selector, BorderLayout.NORTH)
        AiProvider.entries.forEach { value ->
                val fields = inputs.getValue(value)
                cards.add(SettingsForm().apply {
                    border = JBUI.Borders.empty()
                    row("AI CLI executable", fields.executable)
                    note("${value.label}: leave blank to discover ${value.executable}. Enter an executable path, without quotes or command arguments. Sign in with ${value.executable} login in a terminal.")
                    row("AI model", fields.model)
                    row("Timeout per AI request (minutes)", fields.timeout)
                    row("Maximum findings per review", fields.findings)
                    row("Maximum files per review batch", fields.files)
                    row("Target source characters per batch", fields.characters)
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
        private fun number(value: Int, min: Int, max: Int) = JSpinner(SpinnerNumberModel(value, min, max, 1))
        private fun JSpinner.int(): Int { commitEdit(); return (value as Number).toInt() }
    }
}
