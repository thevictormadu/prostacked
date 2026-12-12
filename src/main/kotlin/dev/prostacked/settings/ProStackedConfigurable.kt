package dev.prostacked.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.Project
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.*
import java.nio.file.Path
import java.time.Duration
import javax.swing.*

class ProStackedConfigurable(private val project: Project) : SearchableConfigurable {
    private var panel: JComponent? = null
    private val gh = JBTextField(); private val copilot = JBTextField(); private val git = JBTextField()
    private val modelField = JBTextField()
    private val timeout = number(15, 1, 60); private val findings = number(20, 1, 100)
    private val files = number(40, 1, 100); private val characters = number(30000, 1000, 50000)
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
                note("Paths and Copilot runtime settings apply to this machine. Leave paths blank to discover installed tools.")
                row("GitHub CLI executable", gh); row("Copilot CLI executable", copilot); row("Git executable", git)
                note("Enter the executable file path, without quotes or command arguments. Sign in using gh auth login and copilot login in a terminal.")
                val check = JButton("Check connection").apply {
                    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                    addActionListener { checkConnection(this) }
                }
                row("", check); row("", connectionStatus)
                row("Copilot model (blank = CLI default)", modelField)
                row("Timeout per AI request (minutes)", timeout); row("Maximum findings per review", findings)
                row("Maximum files per review batch", files); row("Target source characters per batch", characters)
                note("AI actions send code to Copilot. Reviews create private drafts. Publishing remains an explicit action. No access tokens are stored here.")
            })
            addTab("Review focus", form {
                note("Review preferences apply to this project and are included in review, feedback analysis and fix prompts.")
                row("Review scope", scope)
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
    private fun tools() = ToolSettingsState(gh.text.trim(), copilot.text.trim(), git.text.trim(),
        CopilotOptions(modelField.text.trim(), timeout.int(), findings.int(), files.int(), characters.int()))
    private fun preferences() = ReviewPreferences(architecture.selected(), boundaries.text, scope.selected(),
        correctness.isSelected, security.isSelected, tests.isSelected, maintainability.isSelected, performance.isSelected, compatibility.isSelected,
        formatting.selected(), naming.text, comments.selected(), dependencies.selected(), annotations.selected(),
        parameters.int(), methodLines.int(), fileLines.int(), nesting.int(), complexity.int(), lineWidth.int(), instructions.text)
    override fun isModified() = panel != null && runCatching { tools() != ProStackedToolSettings.get().state || preferences() != ProStackedReviewSettings.get(project).state }.getOrDefault(true)
    override fun apply() {
        try {
            val toolState = tools(); val reviewState = preferences()
            toolState.copilot.validate(); reviewState.validate()
            val runner = ProcessRunner { toolState.overrides() }
            toolState.overrides().keys.forEach(runner::executable)
            ProStackedToolSettings.get().loadState(toolState)
            ProStackedReviewSettings.get(project).loadState(reviewState)
        } catch (e: Exception) { throw ConfigurationException(e.message ?: "Invalid ProStacked settings") }
    }
    override fun reset() {
        val t = ProStackedToolSettings.get().state
        gh.text = t.ghPath; copilot.text = t.copilotPath; git.text = t.gitPath; modelField.text = t.copilot.model
        timeout.value = t.copilot.timeoutMinutes; findings.value = t.copilot.maxFindings; files.value = t.copilot.maxFiles; characters.value = t.copilot.maxFileCharacters
        val r = ProStackedReviewSettings.get(project).state
        architecture.selectedItem = r.architecture; boundaries.text = r.boundaries; scope.selectedItem = r.scope
        correctness.isSelected = r.correctness; security.isSelected = r.security; tests.isSelected = r.tests
        maintainability.isSelected = r.maintainability; performance.isSelected = r.performance; compatibility.isSelected = r.compatibility
        formatting.selectedItem = r.formatting; naming.text = r.naming; comments.selectedItem = r.comments
        dependencies.selectedItem = r.dependencies; annotations.selectedItem = r.annotations
        parameters.value = r.maxParameters; methodLines.value = r.maxMethodLines; fileLines.value = r.maxFileLines
        nesting.value = r.maxNesting; complexity.value = r.maxComplexity; lineWidth.value = r.lineWidth; instructions.text = r.customInstructions
    }
    private fun checkConnection(button: JButton) {
        val state = tools()
        button.isEnabled = false; connectionStatus.text = "Checking installed tools and GitHub sign-in…"
        ApplicationManager.getApplication().executeOnPooledThread {
            val runner = ProcessRunner { state.overrides() }
            val root = Path.of(project.basePath ?: System.getProperty("user.home"))
            val lines = listOf("Git" to listOf("git", "--version"), "GitHub CLI" to listOf("gh", "--version"),
                "GitHub account" to listOf("gh", "api", "user", "--jq", ".login"),
                "Stacks" to listOf("gh", "stack", "--help"), "Copilot CLI" to listOf("copilot", "--version")).map { (label, args) ->
                runCatching {
                    val output = runner.run(root, args, timeout = Duration.ofSeconds(20))
                    if (output.code == 0) "$label: ${if (label == "Stacks") "available" else output.stdout.lineSequence().firstOrNull().orEmpty().take(150)}"
                    else "$label: unavailable${if (label == "GitHub account") "; run gh auth login" else "; check installation and path"}"
                }.getOrElse { "$label: unavailable; check executable path" }
            }
            SwingUtilities.invokeLater {
                if (!disposed && !project.isDisposed) {
                    connectionStatus.text = (lines + "Copilot access is verified when an AI action runs; this check makes no AI request.").joinToString("\n")
                    button.isEnabled = true
                }
            }
        }
    }
    override fun disposeUIResources() { disposed = true; panel = null }

    private class Form : JPanel(GridBagLayout()) {
        private var row = 0
        init { border = JBUI.Borders.empty(12) }
        fun row(label: String, component: JComponent) {
            val constraints = GridBagConstraints().apply { gridy = row++; anchor = GridBagConstraints.NORTHWEST; insets = JBUI.insets(5, 0, 5, 12) }
            constraints.gridx = 0
            add(JBLabel(label).apply { labelFor = component }, constraints)
            constraints.gridx = 1; constraints.weightx = 1.0; constraints.fill = GridBagConstraints.HORIZONTAL
            add(component, constraints)
        }
        fun note(text: String) {
            add(JBTextArea(text).apply {
                isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true; columns = 50
                foreground = com.intellij.ui.JBColor.GRAY; font = UIManager.getFont("Label.font")
            }, GridBagConstraints().apply {
                gridx = 0; gridy = row++; gridwidth = 2; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL; insets = JBUI.insets(8, 0)
            })
        }
    }
    private fun form(content: Form.() -> Unit) = JBScrollPane(JPanel(BorderLayout()).apply {
        add(Form().apply(content), BorderLayout.NORTH)
    }).apply { border = JBUI.Borders.empty() }
    companion object {
        private fun number(value: Int, min: Int = 0, max: Int = 10000) = JSpinner(SpinnerNumberModel(value, min, max, 1))
        private fun choice(vararg values: String) = JComboBox(values)
        private fun area() = JBTextArea(4, 35).apply { lineWrap = true; wrapStyleWord = true }
        private fun JSpinner.int(): Int { commitEdit(); return (value as Number).toInt() }
        private fun JComboBox<String>.selected() = selectedItem as String
    }
}
