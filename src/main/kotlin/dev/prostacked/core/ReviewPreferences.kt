package dev.prostacked.core

/** User preferences are guidance, never a substitute for CI or measured CodeScene results. */
data class ReviewPreferences(
    var architecture: String = "Follow project conventions",
    var boundaries: String = "",
    var scope: String = "New or worsened issues",
    var correctness: Boolean = true,
    var security: Boolean = true,
    var tests: Boolean = true,
    var maintainability: Boolean = true,
    var performance: Boolean = true,
    var compatibility: Boolean = true,
    var formatting: String = "Follow repository formatter and .editorconfig",
    var naming: String = "Follow project conventions",
    var comments: String = "Explain intent and non-obvious decisions",
    var dependencies: String = "Follow project conventions",
    var annotations: String = "Follow project conventions",
    var maxParameters: Int = 5,
    var maxMethodLines: Int = 50,
    var maxFileLines: Int = 500,
    var maxNesting: Int = 3,
    var maxComplexity: Int = 10,
    var lineWidth: Int = 0,
    var customInstructions: String = "",
    var includeProjectInstructions: Boolean = false,
    var includeHomeInstructions: Boolean = false,
) {
    fun validate() {
        listOf(maxParameters, maxMethodLines, maxFileLines, maxNesting, maxComplexity, lineWidth).forEach {
            require(it in 0..10000) { "Review limits must be between 0 and 10,000; 0 disables a limit." }
        }
        require(boundaries.length + customInstructions.length <= 16000) { "Architecture notes and custom instructions must total at most 16,000 characters." }
    }
    fun prompt(): String {
        validate()
        val focus = listOfNotNull(
            "correctness, error handling, concurrency and data integrity".takeIf { correctness },
            "security and unsafe input handling".takeIf { security },
            "test coverage, meaningful assertions and test duplication".takeIf { tests },
            "cohesion, responsibility boundaries, duplication, complex conditions and primitive obsession".takeIf { maintainability },
            "performance and resource lifecycle".takeIf { performance },
            "public API and backward compatibility".takeIf { compatibility })
        val limits = listOf("parameters per function" to maxParameters, "lines per function" to maxMethodLines,
            "lines per file" to maxFileLines, "nesting depth" to maxNesting, "cyclomatic complexity" to maxComplexity,
            "line width" to lineWidth).filter { it.second > 0 }.joinToString("; ") { "${it.first}: ${it.second}" }
        return """
            PROJECT REVIEW PREFERENCES (human-configured guidance):
            Scope: $scope. Anchor findings to the published changes. Do not request unrelated legacy cleanup.
            Focus: ${focus.joinToString("; ").ifBlank { "Only explicitly configured conventions" }}.
            Architecture: $architecture. Boundaries: ${boundaries.ifBlank { "Infer existing boundaries; do not invent requirements." }}
            Formatting: $formatting. Naming: $naming.
            Comments: $comments. Dependencies: $dependencies. Annotations/metaprogramming: $annotations.
            Advisory limits (0/omitted means disabled): ${limits.ifBlank { "none" }}.
            These limits are team preferences, not CodeScene defaults. Explain impact and exceptions before reporting a style issue.
            Respect repository conventions when a preference says to follow the project. Do not fabricate measurements,
            CodeScene scores, hotspot history, test results or quality-gate passes. Report only evidence-backed findings.
            Additional guidance: ${customInstructions.ifBlank { "None." }}
            END PROJECT REVIEW PREFERENCES
        """.trimIndent()
    }
}

data class CopilotOptions(var model: String = "", var timeoutMinutes: Int = 15,
                          var maxFindings: Int = 20, var maxFiles: Int = 40, var maxFileCharacters: Int = 30000) {
    fun validate() {
        require(timeoutMinutes in 1..60) { "AI timeout must be 1–60 minutes." }
        require(maxFindings in 1..100) { "Maximum findings must be 1–100." }
        require(maxFiles in 1..100) { "Maximum files per review batch must be 1–100." }
        require(maxFileCharacters in 1000..50000) { "Target source characters per batch must be 1,000–50,000." }
        require(model.length <= 100 && model.none { it.isISOControl() }) { "Enter a valid AI model identifier." }
    }
}
