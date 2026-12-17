package dev.prostacked.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.JBIntSpinner
import dev.prostacked.ProStackedBundle.message
import com.intellij.ui.dsl.builder.*
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.nio.file.Path
import java.time.Duration
import javax.swing.*

class ProStackedConfigurable : SearchableConfigurable {
    private var panel: JComponent? = null
    private val gh = executableField(); private val git = executableField()
    private val aiSettings = AiProviderSettingsPanel()
    private val projectInstructions = JBCheckBox(message("settings.include.project.instruction.files"))
    private val homeInstructions = JBCheckBox(message("settings.include.home.folder.instruction.files"))
    private val architecture = choice("Follow project conventions", "Layered", "Domain-driven", "Feature-based / vertical slices", "Clean / hexagonal", "Custom boundaries below")
    private val boundaries = area()
    private val scope = choice("New or worsened issues", "All issues in changed files")
    private val correctness = JBCheckBox(message("settings.correctness.concurrency.and.data.integrity"))
    private val security = JBCheckBox(message("settings.security.and.input.validation"))
    private val tests = JBCheckBox(message("settings.tests.and.assertions"))
    private val maintainability = JBCheckBox(message("settings.maintainability.cohesion.and.duplication"))
    private val performance = JBCheckBox(message("settings.performance.and.resource.lifecycle"))
    private val compatibility = JBCheckBox(message("settings.api.and.backward.compatibility"))
    private val formatting = choice("Follow repository formatter and .editorconfig", "Prefer minimal formatting changes", "Use custom guidance below")
    private val naming = JBTextField()
    private val comments = choice("Explain intent and non-obvious decisions", "Follow project conventions", "Document public APIs", "Minimal comments; prefer clear names")
    private val dependencies = choice("Follow project conventions", "Prefer standard library and explicit code", "Prefer established maintained libraries")
    private val annotations = choice("Follow project conventions", "Prefer explicit code over annotations / code generation", "Prefer idiomatic framework annotations")
    private val parameters = number(); private val methodLines = number(); private val fileLines = number()
    private val nesting = number(); private val complexity = number(); private val lineWidth = number()
    private val instructions = area()
    private val connectionStatus = JBTextArea(4, 35).apply { isEditable = false; lineWrap = true; wrapStyleWord = true; isOpaque = false; isVisible = false }
    private var disposed = false

    override fun getId() = "dev.prostacked.settings"
    override fun getDisplayName() = "ProStacked"
    override fun createComponent(): JComponent {
        disposed = false
        return panel ?: JBTabbedPane().apply {
            addTab(message("settings.tools.connection"), page {
                row { comment(message("settings.all.settings.on.this.page")) }
                row(message("settings.github.cli")) { cell(gh).align(AlignX.FILL) }
                row(message("settings.git")) { cell(git).align(AlignX.FILL) }
                row { comment(message("settings.manual.review.uses.git.and")) }
                group(message("settings.optional.ai.provider")) {
                    row { cell(aiSettings).align(AlignX.FILL) }
                    row { comment(message("settings.ai.actions.send.code.to")) }
                }
                row { button(message("settings.check.connection")) { checkConnection(it.source as JButton) } }
                row { cell(connectionStatus).align(AlignX.FILL) }
            })
            addTab(message("settings.review.focus"), page {
                row { comment(message("settings.review.preferences.apply.to.all")) }
                row(message("settings.review.scope")) { cell(scope) }
                group(message("settings.instruction.files")) {
                    row { cell(projectInstructions) }
                    row { cell(homeInstructions) }
                    row { comment(message("settings.include.coding.guidance.from.agents")) }
                }
                group(message("settings.focus.areas")) {
                    listOf(correctness, security, tests, maintainability, performance, compatibility).forEach { box -> row { cell(box) } }
                }
                group(message("settings.architecture")) {
                    row(message("settings.style")) { cell(architecture) }
                    row { scrollCell(boundaries).align(AlignX.FILL).label(message("settings.module.layer.boundaries"), LabelPosition.TOP)
                        .comment(message("settings.describe.allowed.dependency.directions.domains")) }
                }
            })
            addTab(message("settings.conventions.limits"), page {
                row(message("settings.formatting")) { cell(formatting) }
                row(message("settings.naming.conventions")) { cell(naming).align(AlignX.FILL) }
                row(message("settings.comments")) { cell(comments) }
                row(message("settings.dependencies")) { cell(dependencies) }
                row(message("settings.annotations.generated.code")) { cell(annotations) }
                group(message("settings.limits")) {
                    row { comment(message("settings.advisory.starting.limits.not.codescene")) }
                    row(message("settings.maximum.parameters.per.function")) { cell(parameters) }
                    row(message("settings.maximum.lines.per.function")) { cell(methodLines) }
                    row(message("settings.maximum.lines.per.file")) { cell(fileLines) }
                    row(message("settings.maximum.nesting.depth")) { cell(nesting) }
                    row(message("settings.maximum.cyclomatic.complexity")) { cell(complexity) }
                    row(message("settings.preferred.line.width")) { cell(lineWidth) }
                }
                row { scrollCell(instructions).align(AlignX.FILL).label(message("settings.additional.review.guidance"), LabelPosition.TOP)
                    .comment(message("settings.the.reviewer.must.explain.impact")) }
            })
            panel = this
            reset()
        }
    }
    private fun tools() = aiSettings.settings().copy(ghPath = gh.text.trim(), gitPath = git.text.trim())
    private fun preferences() = ReviewPreferences(architecture.selected(), boundaries.text, scope.selected(),
        correctness.isSelected, security.isSelected, tests.isSelected, maintainability.isSelected, performance.isSelected, compatibility.isSelected,
        formatting.selected(), naming.text, comments.selected(), dependencies.selected(), annotations.selected(),
        parameters.int(), methodLines.int(), fileLines.int(), nesting.int(), complexity.int(), lineWidth.int(), instructions.text,
        projectInstructions.isSelected, homeInstructions.isSelected)
    override fun isModified() = panel != null && runCatching { tools() != ProStackedToolSettings.get().state || preferences() != ProStackedReviewSettings.get().state }.getOrDefault(true)
    override fun apply() {
        try {
            val toolState = tools(); val reviewState = preferences()
            toolState.copilot.validate(); toolState.codex.validate(); reviewState.validate()
            val runner = ProcessRunner { toolState.overrides() }
            toolState.overrides().keys.filter { it in setOf("gh", "git", toolState.provider.executable) }.forEach(runner::executable)
            ProStackedToolSettings.get().loadState(toolState)
            ProStackedReviewSettings.get().loadState(reviewState)
        } catch (e: Exception) { throw ConfigurationException(e.message ?: "Invalid ProStacked settings") }
    }
    override fun reset() {
        val t = ProStackedToolSettings.get().state
        gh.text = t.ghPath; git.text = t.gitPath; aiSettings.load(t)
        val r = ProStackedReviewSettings.get().state
        architecture.selectedItem = r.architecture; boundaries.text = r.boundaries; scope.selectedItem = r.scope
        correctness.isSelected = r.correctness; security.isSelected = r.security; tests.isSelected = r.tests
        maintainability.isSelected = r.maintainability; performance.isSelected = r.performance; compatibility.isSelected = r.compatibility
        formatting.selectedItem = r.formatting; naming.text = r.naming; comments.selectedItem = r.comments
        dependencies.selectedItem = r.dependencies; annotations.selectedItem = r.annotations
        parameters.number = r.maxParameters; methodLines.number = r.maxMethodLines; fileLines.number = r.maxFileLines
        nesting.number = r.maxNesting; complexity.number = r.maxComplexity; lineWidth.number = r.lineWidth; instructions.text = r.customInstructions
        projectInstructions.isSelected = r.includeProjectInstructions; homeInstructions.isSelected = r.includeHomeInstructions
    }
    private fun checkConnection(button: JButton) {
        val state = tools()
        val project = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
        val root = Path.of(project?.basePath ?: System.getProperty("user.home"))
        button.isEnabled = false; connectionStatus.isVisible = true; connectionStatus.text = "Checking installed tools and GitHub sign-in…"
        button.icon = com.intellij.ui.AnimatedIcon.Default.INSTANCE
        button.disabledIcon = button.icon
        ApplicationManager.getApplication().executeOnPooledThread {
            val runner = ProcessRunner { state.overrides() }
            fun checkTool(label: String, vararg args: String): Pair<Boolean, String> {
                val result = runCatching { runner.run(root, args.toList(), timeout = Duration.ofSeconds(20)) }.getOrNull()
                val ready = result?.code == 0
                val detail = when {
                    ready && label == "Stacks" -> "available"
                    ready -> result.stdout.lineSequence().firstOrNull().orEmpty().take(150)
                    label == "GitHub account" -> "run gh auth login"
                    label == "Repository" -> "check repository access and the GitHub remote"
                    label == "Stacks" -> "install with gh extension install github/gh-stack"
                    else -> "check installation and executable path"
                }
                return ready to "$label: $detail"
            }
            val required = listOf(checkTool("Git", "git", "--version"), checkTool("GitHub CLI", "gh", "--version"),
                checkTool("GitHub account", "gh", "api", "user", "--jq", ".login")) +
                if (project == null) emptyList() else listOf(checkTool("Repository", "gh", "repo", "view", "--json", "nameWithOwner", "--jq", ".nameWithOwner"))
            val summary = if (required.all { it.first }) "Manual review ready" else "Manual review needs setup"
            val manual = (listOf(summary) + required.map { it.second }).joinToString("\n")
            SwingUtilities.invokeLater {
                if (!disposed && project?.isDisposed != true) connectionStatus.text = "$manual\nChecking optional tools…"
            }
            val stacks = checkTool("Stacks", "gh", "stack", "--help").second
            val ai = checkTool(state.provider.label, state.provider.executable, "--version").second
            SwingUtilities.invokeLater {
                if (!disposed && project?.isDisposed != true) {
                    connectionStatus.text = "$manual\nOptional capabilities\n$stacks\n$ai\nModel access is checked when you run an AI action."
                    button.isEnabled = true
                    button.icon = null; button.disabledIcon = null
                }
            }
        }
    }
    override fun disposeUIResources() { disposed = true; panel = null }

    private fun page(content: Panel.() -> Unit) = JBScrollPane(panel(content).withBorder(JBUI.Borders.empty(10, 16)))
        .apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
    companion object {
        private fun number() = JBIntSpinner(0, 0, 10000)
        private fun choice(vararg values: String) = ComboBox(values)
        private fun area() = JBTextArea(4, 35).apply { lineWrap = true; wrapStyleWord = true }
        private fun JBIntSpinner.int(): Int { commitEdit(); return number }
        private fun JComboBox<String>.selected() = selectedItem as String
    }
}
