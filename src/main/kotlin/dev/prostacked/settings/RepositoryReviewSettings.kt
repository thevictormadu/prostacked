package dev.prostacked.settings

import com.intellij.openapi.components.*

data class RepositoryReviewState(var instructions: MutableMap<String, String> = mutableMapOf(),
                                 var excludedFiles: MutableMap<String, String> = mutableMapOf())

/** Review choices for a whole repository. Application-wide, so every clone and worktree shares them. Never leaves this computer except as AI input. */
@Service(Service.Level.APP)
@State(name = "ProStackedRepositoryReview", storages = [Storage(value = "prostacked-review-repositories.xml", roamingType = RoamingType.DISABLED)])
class RepositoryReviewSettings : PersistentStateComponent<RepositoryReviewState> {
    private var value = RepositoryReviewState()
    override fun getState() = value
    override fun loadState(state: RepositoryReviewState) { value = state }
    private fun set(map: MutableMap<String, String>, repository: String, text: String) { if (text.isBlank()) map.remove(repository) else map[repository] = text }
    fun instructions(repository: String) = value.instructions[repository].orEmpty()
    fun setInstructions(repository: String, text: String) = set(value.instructions, repository, text)
    fun excluded(repository: String): Set<String> = value.excludedFiles[repository]?.lines()?.toSet().orEmpty()
    fun setExcluded(repository: String, files: Set<String>) = set(value.excludedFiles, repository, files.sorted().joinToString("\n"))
    companion object { fun get() = service<RepositoryReviewSettings>() }
}
