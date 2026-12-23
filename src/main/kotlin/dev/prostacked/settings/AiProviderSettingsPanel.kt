package dev.prostacked.settings

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.dsl.builder.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import javax.swing.*

internal class AiProviderSettingsPanel : JPanel(BorderLayout()) {
    internal class Inputs(provider: AiProvider) {
        val executable = executableField()
        // Discovery uses the executable typed here, even before Apply.
        val model = dev.prostacked.ui.ReviewModelPicker(provider, ProcessRunner {
            ProStackedToolSettings.get().state.overrides() + executable.text.trim().takeIf(String::isNotEmpty)?.let { mapOf(provider.executable to it) }.orEmpty()
        })
        val reload = com.intellij.ui.components.ActionLink("Reload") { model.refreshModels() }.also { link ->
            link.toolTipText = "Ask ${provider.label} for its models again"
            model.loadingChanged = { loading -> link.isEnabled = !loading; link.text = if (loading) "Loading…" else "Reload" }
        }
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
    /** "None" is first and the default: AI features stay off until a provider is chosen. */
    val selector = ComboBox<Any>((listOf<Any>(NONE) + AiProvider.entries).toTypedArray()).apply {
        renderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean) =
                super.getListCellRendererComponent(list, (value as? AiProvider)?.label ?: NONE, index, selected, focus).apply {
                    (this as JLabel).icon = (value as? AiProvider)?.let(dev.prostacked.ui.AiProviderBranding::icon)
                    iconTextGap = JBUI.scale(6)
                }
        }
        accessibleContext.accessibleName = "AI provider"
    }
    private val sections = mutableMapOf<AiProvider, RowsRange>()
    var provider: AiProvider? = null; private set
    private lateinit var off: Row
    private lateinit var privacy: Row

    init {
        isOpaque = false
        add(panel {
            row("Provider:") { cell(selector) }
            off = row {
                comment("AI features are off. Choose a provider to turn on AI reviews, feedback analysis, fixes and PR descriptions. " +
                    "Nothing is sent to an AI provider until you do.")
            }
            AiProvider.entries.forEach { value ->
                val fields = inputs.getValue(value)
                sections[value] = rowsRange {
                    row("Executable:") {
                        cell(fields.executable).align(AlignX.FILL)
                            .comment("Leave blank to find <code>${value.executable}</code> on your PATH. " +
                                "Enter a path without quotes or arguments. Sign in with <code>${value.login}</code> in a terminal.")
                    }
                    row("Model:") {
                        cell(fields.model).gap(RightGap.SMALL)
                        cell(fields.reload)
                    }.rowComment("CLI default uses the provider's own default model. Choose Reload after installing or signing in.")
                    group("Request Limits") {
                        row("Request timeout:") { cell(fields.timeout).gap(RightGap.SMALL); label("minutes") }
                        row("Maximum findings:") { cell(fields.findings) }
                        row("Maximum files per batch:") { cell(fields.files) }
                        row("Batch size:") {
                            cell(fields.characters).gap(RightGap.SMALL); label("characters")
                        }.rowComment("Large reviews are split into batches. Smaller batches are slower but more focused.")
                    }
                }
            }
            privacy = row {
                comment("AI actions send code to the selected provider. Reviews create unpublished comments; " +
                    "publishing is always your choice. ProStacked stores no access tokens.")
            }
        })
        selector.addActionListener { select(selector.selectedItem as? AiProvider) }
        select(null)
    }

    fun select(value: AiProvider?) {
        provider = value
        val item = value ?: NONE
        if (selector.selectedItem != item) selector.selectedItem = item
        off.visible(value == null); privacy.visible(value != null)
        sections.forEach { (key, rows) -> rows.visible(key == value) }
        revalidate(); repaint()
    }
    fun load(state: ToolSettingsState) {
        inputs.forEach { (value, fields) -> fields.load(state.path(value), state.options(value)) }
        select(state.provider)
    }
    fun settings(): ToolSettingsState {
        fun path(value: AiProvider) = inputs.getValue(value).executable.text.trim()
        fun options(value: AiProvider) = inputs.getValue(value).options()
        return ToolSettingsState(provider = provider,
            copilotPath = path(AiProvider.COPILOT), copilot = options(AiProvider.COPILOT),
            codexPath = path(AiProvider.CODEX), codex = options(AiProvider.CODEX),
            claudePath = path(AiProvider.CLAUDE), claude = options(AiProvider.CLAUDE),
            geminiPath = path(AiProvider.GEMINI), gemini = options(AiProvider.GEMINI))
    }
    companion object {
        const val NONE = "None"
        private fun JBIntSpinner.int(): Int { commitEdit(); return number }
    }
}
