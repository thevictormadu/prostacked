package dev.prostacked.settings

import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.util.ui.JBUI
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.*
import dev.prostacked.core.AiProvider
import dev.prostacked.core.ProcessRunner
import dev.prostacked.core.ReviewPreferences
import javax.swing.JComponent

/** Tools › ProStacked › AI Provider. Only the AI fields of the shared tool state are edited here. */
class AiProviderConfigurable : SearchableConfigurable {
    private var panel: JComponent? = null
    private var ai: AiProviderSettingsPanel? = null
    override fun getId() = ID
    override fun getDisplayName() = "AI Provider"
    override fun createComponent(): JComponent = panel ?: AiProviderSettingsPanel().also { ai = it; panel = it; reset() }
    private fun edited() = ProStackedToolSettings.get().state.let { saved ->
        requireNotNull(ai).settings().copy(ghPath = saved.ghPath, gitPath = saved.gitPath)
    }
    override fun isModified() = ai != null && runCatching { edited() != ProStackedToolSettings.get().state }.getOrDefault(true)
    override fun apply() {
        try {
            val next = edited()
            AiProvider.entries.forEach { next.options(it).validate() }
            val runner = ProcessRunner { next.overrides() }
            val executables = AiProvider.entries.map { it.executable }
            next.overrides().keys.filter { it in executables }.forEach(runner::executable)
            ProStackedToolSettings.get().loadState(next)
        } catch (e: Exception) { throw ConfigurationException(e.message ?: "Invalid AI provider settings") }
        com.intellij.openapi.application.ApplicationManager.getApplication().messageBus
            .syncPublisher(AiSettingsListener.TOPIC).changed()
    }
    override fun reset() { ai?.load(ProStackedToolSettings.get().state) }
    override fun disposeUIResources() { panel = null; ai = null }
    companion object { const val ID = "dev.prostacked.settings.ai" }
}

/** Shared apply/reset for the two pages that each edit part of [ReviewPreferences]. */
abstract class ReviewPreferencesConfigurable : SearchableConfigurable {
    private var panel: JComponent? = null
    internal abstract fun build(): DialogPanel
    internal abstract fun edit(saved: ReviewPreferences): ReviewPreferences
    internal abstract fun load(saved: ReviewPreferences)
    override fun createComponent(): JComponent = panel ?: build().also { panel = it; reset() }
    override fun isModified() = panel != null && ProStackedReviewSettings.get().state.let { runCatching { edit(it.copy()) != it }.getOrDefault(true) }
    override fun apply() {
        val next = edit(ProStackedReviewSettings.get().state.copy())
        try { next.validate() } catch (e: Exception) { throw ConfigurationException(e.message ?: "Invalid review settings") }
        ProStackedReviewSettings.get().loadState(next)
    }
    override fun reset() { if (panel != null) load(ProStackedReviewSettings.get().state) }
    override fun disposeUIResources() { panel = null }

    protected companion object {
        /** ComboBox caps its default width, which truncates long options in the field and its popup. */
        fun choice(vararg values: String) = ComboBox(values).apply {
            val metrics = getFontMetrics(font)
            setMinimumAndPreferredWidth(values.maxOf { metrics.stringWidth(it) } + JBUI.scale(56))
        }
        fun area() = JBTextArea(4, 40).apply { lineWrap = true; wrapStyleWord = true }
        fun number() = JBIntSpinner(0, 0, 10000)
        fun JBIntSpinner.int(): Int { commitEdit(); return number }
        fun ComboBox<String>.value() = selectedItem as String
    }
}

/** Tools › ProStacked › AI Review: what AI reviews report and which guidance they read. */
class AiReviewConfigurable : ReviewPreferencesConfigurable() {
    private lateinit var newIssues: JBRadioButton
    private lateinit var allIssues: JBRadioButton
    private val correctness = JBCheckBox("Correctness, concurrency and data integrity")
    private val security = JBCheckBox("Security and input validation")
    private val tests = JBCheckBox("Tests and assertions")
    private val maintainability = JBCheckBox("Maintainability, cohesion and duplication")
    private val performance = JBCheckBox("Performance and resource lifecycle")
    private val compatibility = JBCheckBox("API and backward compatibility")
    private val projectInstructions = JBCheckBox("Project instruction files")
    private val homeInstructions = JBCheckBox("Home-folder instruction files")
    private val architecture = choice("Follow project conventions", "Layered", "Domain-driven", "Feature-based / vertical slices",
        "Clean / hexagonal", "Custom boundaries below")
    private val boundaries = area()

    override fun getId() = ID
    override fun getDisplayName() = "AI Review"
    override fun build() = panel {
        row { comment("Used by AI review, feedback analysis and fix prompts in every project.") }
        buttonsGroup {
            row("Report:") {
                newIssues = radioButton("New or worsened issues").component
                allIssues = radioButton("All issues in changed files").component
            }
        }
        group("Focus Areas") {
            listOf(correctness, security, tests, maintainability, performance, compatibility).forEach { row { cell(it) } }
        }
        group("Guidance Files") {
            row {
                cell(projectInstructions).comment("AGENTS.md, CLAUDE.md, GEMINI.md, Copilot instructions, and Cursor and Claude rules, from the PR's base branch. " +
                    "Rules for a folder or file type only apply to matching files. Leave single files out in the AI dialogs.")
            }
            row {
                cell(homeInstructions).comment("Instruction files in ~/.codex (or CODEX_HOME), ~/.copilot, ~/.claude and ~/.gemini. Your home folder is not scanned.")
            }
            row { comment("Included files are sent to the selected AI provider.") }
        }
        group("Architecture") {
            row("Style:") { cell(architecture) }
            row {
                scrollCell(boundaries).align(AlignX.FILL).label("Module and layer boundaries:", LabelPosition.TOP)
                    .comment("Allowed dependency directions, domains or exceptions. Leave blank to follow project conventions.")
            }
        }
    }
    override fun edit(saved: ReviewPreferences) = saved.copy(
        scope = if (allIssues.isSelected) allIssues.text else newIssues.text,
        correctness = correctness.isSelected, security = security.isSelected, tests = tests.isSelected,
        maintainability = maintainability.isSelected, performance = performance.isSelected, compatibility = compatibility.isSelected,
        includeProjectInstructions = projectInstructions.isSelected, includeHomeInstructions = homeInstructions.isSelected,
        architecture = architecture.value(), boundaries = boundaries.text)
    override fun load(saved: ReviewPreferences) {
        allIssues.isSelected = saved.scope == allIssues.text; newIssues.isSelected = !allIssues.isSelected
        correctness.isSelected = saved.correctness; security.isSelected = saved.security; tests.isSelected = saved.tests
        maintainability.isSelected = saved.maintainability; performance.isSelected = saved.performance
        compatibility.isSelected = saved.compatibility
        projectInstructions.isSelected = saved.includeProjectInstructions; homeInstructions.isSelected = saved.includeHomeInstructions
        architecture.selectedItem = saved.architecture; boundaries.text = saved.boundaries
    }
    companion object { const val ID = "dev.prostacked.settings.review" }
}

/** Tools › ProStacked › Code Conventions: style preferences and advisory limits. */
class CodeConventionsConfigurable : ReviewPreferencesConfigurable() {
    private val formatting = choice("Follow repository formatter and .editorconfig", "Prefer minimal formatting changes", "Use custom guidance below")
    private val naming = JBTextField()
    private val comments = choice("Explain intent and non-obvious decisions", "Follow project conventions", "Document public APIs",
        "Minimal comments; prefer clear names")
    private val dependencies = choice("Follow project conventions", "Prefer standard library and explicit code", "Prefer established maintained libraries")
    private val annotations = choice("Follow project conventions", "Prefer explicit code over annotations / code generation",
        "Prefer idiomatic framework annotations")
    private val parameters = number(); private val methodLines = number(); private val fileLines = number()
    private val nesting = number(); private val complexity = number(); private val lineWidth = number()
    private val instructions = area()

    override fun getId() = ID
    override fun getDisplayName() = "Code Conventions"
    override fun build() = panel {
        row { comment("Guides AI reviews and fixes in every project. CI and branch protections remain authoritative.") }
        group("Style") {
            row("Formatting:") { cell(formatting) }
            row("Naming:") { cell(naming).columns(COLUMNS_LARGE) }
            row("Comments:") { cell(comments) }
            row("Dependencies:") { cell(dependencies) }
            row("Annotations:") { cell(annotations) }
        }
        group("Limits") {
            row { comment("Advisory starting points, not merge gates. Set 0 to turn a limit off.") }
            row("Parameters per function:") { cell(parameters) }
            row("Lines per function:") { cell(methodLines) }
            row("Lines per file:") { cell(fileLines) }
            row("Nesting depth:") { cell(nesting) }
            row("Cyclomatic complexity:") { cell(complexity) }
            row("Line width:") { cell(lineWidth).gap(RightGap.SMALL); label("characters") }
        }
        group("Additional Guidance") {
            row {
                scrollCell(instructions).align(AlignX.FILL)
                    .comment("The reviewer explains impact, respects justified exceptions and avoids speculative findings.")
            }
        }
    }
    override fun edit(saved: ReviewPreferences) = saved.copy(
        formatting = formatting.value(), naming = naming.text, comments = comments.value(), dependencies = dependencies.value(),
        annotations = annotations.value(), maxParameters = parameters.int(), maxMethodLines = methodLines.int(),
        maxFileLines = fileLines.int(), maxNesting = nesting.int(), maxComplexity = complexity.int(), lineWidth = lineWidth.int(),
        customInstructions = instructions.text)
    override fun load(saved: ReviewPreferences) {
        formatting.selectedItem = saved.formatting; naming.text = saved.naming; comments.selectedItem = saved.comments
        dependencies.selectedItem = saved.dependencies; annotations.selectedItem = saved.annotations
        parameters.number = saved.maxParameters; methodLines.number = saved.maxMethodLines; fileLines.number = saved.maxFileLines
        nesting.number = saved.maxNesting; complexity.number = saved.maxComplexity; lineWidth.number = saved.lineWidth
        instructions.text = saved.customInstructions
    }
    companion object { const val ID = "dev.prostacked.settings.conventions" }
}
