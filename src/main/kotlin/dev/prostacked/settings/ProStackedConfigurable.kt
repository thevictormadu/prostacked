package dev.prostacked.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import java.nio.file.Path
import java.time.Duration
import javax.swing.*

class ProStackedConfigurable : SearchableConfigurable {
    private var panel: JComponent? = null
    private val gh = JBTextField(); private val git = JBTextField()
    private val aiSettings = AiProviderSettingsPanel()
    private val projectInstructions = JBCheckBox("Include project instruction files")
    private val homeInstructions = JBCheckBox("Include home-folder instruction files")
    private val architecture = choice("Follow project conventions", "Layered", "Domain-driven", "Feature-based / vertical slices", "Clean / hexagonal", "Custom boundaries below")
    private val boundaries = area()
    private val scope = choice("New or worsened issues", "All issues in changed files")
    private val correctness = JBCheckBox("Correctness, concurrency and data integrity")
    private val security = JBCheckBox("Security and input validation")
    private val tests = JBCheckBox("Tests and assertions")
    private val maintainability = JBCheckBox("Maintainability, cohesion and duplication")
    private val performance = JBCheckBox("Performance and resource lifecycle")
    private val compatibility = JBCheckBox("API and backward compatibility")
    private val formatting = choice("Follow repository formatter and .editorconfig", "Prefer minimal formatting changes", "Use custom guidance below")
    private val naming = JBTextField()
    private val comments = choice("Explain intent and non-obvious decisions", "Follow project conventions", "Document public APIs", "Minimal comments; prefer clear names")
    private val dependencies = choice("Follow project conventions", "Prefer standard library and explicit code", "Prefer established maintained libraries")
    private val annotations = choice("Follow project conventions", "Prefer explicit code over annotations / code generation", "Prefer idiomatic framework annotations")
    private val parameters = number(5); private val methodLines = number(50); private val fileLines = number(500)
    private val nesting = number(3); private val complexity = number(10); private val lineWidth = number(0)
    private val instructions = area()
    private val connectionStatus = JBTextArea(4, 35).apply { isEditable = false; lineWrap = true; wrapStyleWord = true; isOpaque = false }
    private var disposed = false

    override fun getId() = "dev.prostacked.settings"
    override fun getDisplayName() = "ProStacked"
    override fun createComponent(): JComponent {
        disposed = false
        return panel ?: JBTabbedPane().apply {
            addTab("Tools & connection", form {
                note("All settings on this page apply to all projects. Tool paths are specific to this machine. Leave paths blank to discover installed tools.")
                row("GitHub CLI executable", gh); row("Git executable", git)
                note("Manual review uses Git and GitHub CLI. Sign in with gh auth login. Stack authoring and AI are optional.")
                row("Optional AI provider", aiSettings)
                val check = JButton("Check connection").apply {
                    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                    addActionListener { checkConnection(this) }
                }
                row("", check); row("", connectionStatus)
                note("AI actions send code to the selected provider. Reviews create unpublished comments. Publishing remains an explicit action. No access tokens are stored here.")
            })
            addTab("Review focus", form {
                note("Review preferences apply to all projects and are included in review, feedback analysis and fix prompts.")
                row("Review scope", scope)
                row("Instruction files", projectInstructions); row("", homeInstructions)
                note("Include coding guidance from AGENTS.md, AGENTS.override.md, CLAUDE.md, copilot-instructions.md, .github/copilot-instructions.md and project .github/instructions/*.instructions.md. Home context also checks ~/.codex (or CODEX_HOME) and ~/.copilot. Enabled files are sent to the selected AI provider; no home-folder scan is performed.")
                listOf(correctness, security, tests, maintainability, performance, compatibility).forEach { row("", it) }
                row("Architecture", architecture); row("Module / layer boundaries", JBScrollPane(boundaries))
                note("Describe allowed dependency directions, domains, or exceptions. Follow project conventions is the default.")
            })
            addTab("Conventions & limits", form {
                row("Formatting", formatting); row("Naming conventions", naming); row("Comments", comments)
                row("Dependencies", dependencies); row("Annotations / generated code", annotations)
                note("Advisory starting limits, not CodeScene thresholds or merge gates. Set 0 to disable a limit.")
                row("Maximum parameters per function", parameters); row("Maximum lines per function", methodLines)
                row("Maximum lines per file", fileLines); row("Maximum nesting depth", nesting)
                row("Maximum cyclomatic complexity", complexity); row("Preferred line width", lineWidth)
                row("Additional review guidance", JBScrollPane(instructions))
                note("The reviewer must explain impact, respect justified exceptions, and avoid speculative findings. CI and GitHub branch protections remain authoritative.")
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
        parameters.value = r.maxParameters; methodLines.value = r.maxMethodLines; fileLines.value = r.maxFileLines
        nesting.value = r.maxNesting; complexity.value = r.maxComplexity; lineWidth.value = r.lineWidth; instructions.text = r.customInstructions
        projectInstructions.isSelected = r.includeProjectInstructions; homeInstructions.isSelected = r.includeHomeInstructions
    }
    private fun checkConnection(button: JButton) {
        val state = tools()
        val project = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
        val root = Path.of(project?.basePath ?: System.getProperty("user.home"))
        button.isEnabled = false; connectionStatus.text = "Checking installed tools and GitHub sign-in…"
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

    private fun form(content: SettingsForm.() -> Unit) = JBScrollPane(SettingsForm().apply { content(); finish() })
        .apply { border = JBUI.Borders.empty(); horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
    companion object {
        private fun number(value: Int, min: Int = 0, max: Int = 10000) = JSpinner(SpinnerNumberModel(value, min, max, 1))
        private fun choice(vararg values: String) = JComboBox(values)
        private fun area() = JBTextArea(4, 35).apply { lineWrap = true; wrapStyleWord = true }
        private fun JSpinner.int(): Int { commitEdit(); return (value as Number).toInt() }
        private fun JComboBox<String>.selected() = selectedItem as String
    }
}
