package dev.prostacked.settings

import com.intellij.openapi.components.*
import com.intellij.openapi.project.Project

data class ReviewContextState(var files: MutableMap<String, String> = mutableMapOf(),
                              var instructions: MutableMap<String, String> = mutableMapOf(),
                              var strictScope: MutableMap<String, Boolean> = mutableMapOf(),
                              var stackInstructions: MutableMap<String, String> = mutableMapOf())

/** Absolute file paths stay in local workspace settings, scoped by repository and PR. */
@Service(Service.Level.PROJECT)
@State(name = "ProStackedReviewContext", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class ReviewContextSettings : PersistentStateComponent<ReviewContextState> {
    private var value = ReviewContextState()
    override fun getState() = value
    override fun loadState(state: ReviewContextState) { value = state }
    fun instructions(repository: String, pr: Int) = value.instructions["$repository#$pr"].orEmpty()
    fun setInstructions(repository: String, pr: Int, text: String) {
        if (text.isBlank()) value.instructions.remove("$repository#$pr")
        else value.instructions["$repository#$pr"] = text
    }
    /** Saved on every PR of the stack, so it outlives merged layers. A new layer finds it through the others. */
    fun stackInstructions(repository: String, pr: Int, stack: List<Int>) =
        (listOf(pr) + stack).firstNotNullOfOrNull { value.stackInstructions["$repository#$it"] }.orEmpty()
    fun setStackInstructions(repository: String, stack: List<Int>, text: String) = stack.forEach {
        if (text.isBlank()) value.stackInstructions.remove("$repository#$it") else value.stackInstructions["$repository#$it"] = text
    }
    fun paths(repository: String, pr: Int): List<String> {
        val saved = value.files["$repository#$pr"] ?: return emptyList()
        // Older workspaces store a single absolute path.
        return if (saved.startsWith("[")) dev.prostacked.core.json.fromJson(saved, Array<String>::class.java).toList()
        else listOf(saved)
    }
    fun path(repository: String, pr: Int) = paths(repository, pr).firstOrNull()
    fun setPaths(repository: String, pr: Int, paths: List<String>) {
        set(repository, pr, if (paths.size <= 1) paths.firstOrNull() else dev.prostacked.core.json.toJson(paths))
    }
    private fun hasContext(repository: String, pr: Int) = instructions(repository, pr).isNotBlank() || !path(repository, pr).isNullOrBlank() ||
        !value.stackInstructions["$repository#$pr"].isNullOrBlank()
    fun strictScope(repository: String, pr: Int) = value.strictScope["$repository#$pr"] == true && hasContext(repository, pr)
    fun setStrictScope(repository: String, pr: Int, enabled: Boolean) {
        if (enabled && hasContext(repository, pr))
            value.strictScope["$repository#$pr"] = true
        else value.strictScope.remove("$repository#$pr")
    }
    fun set(repository: String, pr: Int, path: String?) {
        if (path == null) value.files.remove("$repository#$pr") else value.files["$repository#$pr"] = path
    }
    companion object { fun get(project: Project) = project.service<ReviewContextSettings>() }
}
