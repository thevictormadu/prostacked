package dev.prostacked.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.FormBuilder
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
        add(FormBuilder.createFormBuilder().addLabeledComponent("Provider:", selector).panel, BorderLayout.NORTH)
        AiProvider.entries.forEach { value ->
            val fields = inputs.getValue(value)
            val note = JBLabel("<html>${value.label}: leave blank to discover <code>${value.executable}</code>. " +
                "Enter an executable path, without quotes or command arguments. Sign in with <code>${value.executable} login</code> in a terminal.</html>").apply {
                componentStyle = UIUtil.ComponentStyle.SMALL; fontColor = UIUtil.FontColor.BRIGHTER; setAllowAutoWrapping(true) }
            cards.add(FormBuilder.createFormBuilder()
                .addLabeledComponent("Executable:", fields.executable)
                .addComponentToRightColumn(note, 0)
                .addLabeledComponent("Model:", fields.model)
                .addLabeledComponent("Timeout per request (minutes):", fields.timeout)
                .addLabeledComponent("Maximum findings per review:", fields.findings)
                .addLabeledComponent("Maximum files per review batch:", fields.files)
                .addLabeledComponent("Target source characters per batch:", fields.characters)
                .panel, value.name)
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
