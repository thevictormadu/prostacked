package dev.prostacked.settings

import com.intellij.openapi.components.*
import com.intellij.openapi.project.Project
import dev.prostacked.core.CopilotOptions
import dev.prostacked.core.ReviewPreferences
import dev.prostacked.core.AiProvider

/** Never stores tokens; the CLIs retain responsibility for authentication. A null [provider] means AI features are off. */
data class ToolSettingsState(var ghPath: String = "", var copilotPath: String = "", var gitPath: String = "",
                             var copilot: CopilotOptions = CopilotOptions(),
                             var provider: AiProvider? = null, var codexPath: String = "",
                             var codex: CopilotOptions = CopilotOptions(), var claudePath: String = "",
                             var claude: CopilotOptions = CopilotOptions(), var geminiPath: String = "",
                             var gemini: CopilotOptions = CopilotOptions()) {
    fun options(value: AiProvider) = when (value) {
        AiProvider.COPILOT -> copilot
        AiProvider.CODEX -> codex
        AiProvider.CLAUDE -> claude
        AiProvider.GEMINI -> gemini
    }
    fun path(value: AiProvider) = when (value) {
        AiProvider.COPILOT -> copilotPath
        AiProvider.CODEX -> codexPath
        AiProvider.CLAUDE -> claudePath
        AiProvider.GEMINI -> geminiPath
    }
    fun overrides() = mapOf("gh" to ghPath, "copilot" to copilotPath, "codex" to codexPath, "claude" to claudePath, "gemini" to geminiPath, "git" to gitPath)
        .filterValues { it.isNotBlank() }
}
/** Published when AI settings change so open tool windows can show or hide AI actions. */
fun interface AiSettingsListener {
    fun changed()
    companion object {
        @JvmField val TOPIC = com.intellij.util.messages.Topic.create("ProStacked AI settings", AiSettingsListener::class.java)
    }
}

@Service(Service.Level.APP)
@State(name = "ProStackedTools", storages = [Storage(value = "prostacked-tools.xml", roamingType = RoamingType.DISABLED)])
class ProStackedToolSettings : PersistentStateComponent<ToolSettingsState> {
    private var value = ToolSettingsState()
    override fun getState() = value
    override fun loadState(state: ToolSettingsState) { value = state }
    companion object { fun get() = service<ProStackedToolSettings>() }
}
/** Application-wide review preferences, shared by every open project. */
@Service(Service.Level.APP)
@State(name = "ProStackedGlobalReviewPreferences", storages = [Storage("prostacked-review.xml")])
class ProStackedReviewSettings : PersistentStateComponent<ReviewPreferences> {
    private var value = ReviewPreferences()
    private var initialized = false
    override fun getState() = value
    override fun loadState(state: ReviewPreferences) { value = state; initialized = true }
    @Synchronized
    internal fun migrate(previous: List<ReviewPreferences>) {
        if (initialized || previous.isEmpty()) return
        value = previous.firstOrNull { it != ReviewPreferences() }?.copy() ?: value
        initialized = true
    }
    companion object {
        fun get(project: Project? = null): ProStackedReviewSettings = service<ProStackedReviewSettings>().apply {
            if (initialized) return@apply
            val projects = (listOfNotNull(project) + com.intellij.openapi.project.ProjectManager.getInstance().openProjects)
                .distinct().filter { !it.isDisposed && !it.isDefault }
            migrate(projects.map { it.service<LegacyProStackedReviewSettings>().state })
        }
    }
}

/** Reads the previous project storage only to seed global preferences once. */
@Service(Service.Level.PROJECT)
@State(name = "ProStackedReviewPreferences", storages = [Storage("prostacked.xml")])
class LegacyProStackedReviewSettings : PersistentStateComponent<ReviewPreferences> {
    private var value = ReviewPreferences()
    override fun getState() = value
    override fun loadState(state: ReviewPreferences) { value = state }
}
