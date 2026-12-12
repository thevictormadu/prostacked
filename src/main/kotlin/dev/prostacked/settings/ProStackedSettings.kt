package dev.prostacked.settings

import com.intellij.openapi.components.*
import com.intellij.openapi.project.Project
import dev.prostacked.core.CopilotOptions
import dev.prostacked.core.ReviewPreferences
import dev.prostacked.core.AiProvider

/** Never stores tokens; the CLIs retain responsibility for authentication. */
data class ToolSettingsState(var ghPath: String = "", var copilotPath: String = "", var gitPath: String = "",
                             var copilot: CopilotOptions = CopilotOptions(),
                             var provider: AiProvider = AiProvider.COPILOT, var codexPath: String = "",
                             var codex: CopilotOptions = CopilotOptions()) {
    fun options() = if (provider == AiProvider.CODEX) codex else copilot
    fun overrides() = mapOf("gh" to ghPath, "copilot" to copilotPath, "codex" to codexPath, "git" to gitPath).filterValues { it.isNotBlank() }
}
@Service(Service.Level.APP)
@State(name = "ProStackedTools", storages = [Storage(value = "prostacked-tools.xml", roamingType = RoamingType.DISABLED)])
class ProStackedToolSettings : PersistentStateComponent<ToolSettingsState> {
    private var value = ToolSettingsState()
    override fun getState() = value
    override fun loadState(state: ToolSettingsState) { value = state }
    companion object { fun get() = service<ProStackedToolSettings>() }
}
@Service(Service.Level.PROJECT)
@State(name = "ProStackedReviewPreferences", storages = [Storage("prostacked.xml")])
class ProStackedReviewSettings : PersistentStateComponent<ReviewPreferences> {
    private var value = ReviewPreferences()
    override fun getState() = value
    override fun loadState(state: ReviewPreferences) { value = state }
    companion object { fun get(project: Project) = project.service<ProStackedReviewSettings>() }
}
