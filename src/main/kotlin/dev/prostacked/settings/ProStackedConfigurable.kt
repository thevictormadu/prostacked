package dev.prostacked.settings

import com.intellij.ide.DataManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.options.ex.Settings
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.JBLabel
import com.intellij.ui.dsl.builder.*
import dev.prostacked.core.ProcessRunner
import java.awt.Component
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.SwingUtilities

/** Tools › ProStacked: command-line tools and a connection test. AI and review pages are children in the Settings tree. */
class ProStackedConfigurable : SearchableConfigurable {
    private var panel: JComponent? = null
    private val gh = executableField()
    private val git = executableField()
    private val checking = JBLabel("Checking tools and GitHub sign-in…", AnimatedIcon.Default.INSTANCE, JBLabel.LEADING).apply { isVisible = false }
    private val results = ConnectionResultsPanel()
    private var disposed = false

    override fun getId() = ID
    override fun getDisplayName() = "ProStacked"
    override fun createComponent(): JComponent {
        disposed = false
        return panel ?: panel {
            group("Command-Line Tools") {
                row("GitHub CLI:") {
                    cell(gh).align(AlignX.FILL)
                        .comment("Leave blank to find <code>gh</code> on your PATH. Sign in with <code>gh auth login</code> in a terminal.")
                }
                row("Git:") {
                    cell(git).align(AlignX.FILL).comment("Leave blank to find <code>git</code> on your PATH.")
                }
                row {
                    button("Test Connection") { test(it.source as JButton) }
                    cell(checking)
                }
                row { cell(results).align(AlignX.FILL) }
            }
            group("More Settings") {
                row {
                    link("AI Provider") { open(it.source as Component, AiProviderConfigurable.ID) }
                        .comment("Copilot, Codex, Claude Code or Gemini CLI, model and request limits. AI is off until you choose a provider.")
                }
                row {
                    link("AI Review") { open(it.source as Component, AiReviewConfigurable.ID) }
                        .comment("What AI reviews report and which guidance files they read.")
                }
                row {
                    link("Code Conventions") { open(it.source as Component, CodeConventionsConfigurable.ID) }
                        .comment("Style preferences and advisory size limits for AI reviews and fixes.")
                }
            }
            row { comment("These settings apply to all projects. Tool paths are stored only on this computer; no access tokens are stored.") }
        }.also { panel = it; reset() }
    }

    override fun isModified() = panel != null && ProStackedToolSettings.get().state.let { it.ghPath != gh.text.trim() || it.gitPath != git.text.trim() }
    override fun apply() {
        val next = ProStackedToolSettings.get().state.copy(ghPath = gh.text.trim(), gitPath = git.text.trim())
        try {
            val runner = ProcessRunner { next.overrides() }
            next.overrides().keys.filter { it == "gh" || it == "git" }.forEach(runner::executable)
        } catch (e: Exception) { throw ConfigurationException(e.message ?: "Invalid tool path") }
        ProStackedToolSettings.get().loadState(next)
    }
    override fun reset() {
        val state = ProStackedToolSettings.get().state
        gh.text = state.ghPath; git.text = state.gitPath
    }

    private fun test(button: JButton) {
        val state = ProStackedToolSettings.get().state.copy(ghPath = gh.text.trim(), gitPath = git.text.trim())
        val project = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
        val root = Path.of(project?.basePath ?: System.getProperty("user.home"))
        button.isEnabled = false; checking.isVisible = true; results.show(emptyList())
        ApplicationManager.getApplication().executeOnPooledThread {
            val found = checkConnection(ProcessRunner { state.overrides() }, root, project != null, state.provider)
            SwingUtilities.invokeLater {
                if (disposed) return@invokeLater
                checking.isVisible = false; button.isEnabled = true
                results.show(found)
            }
        }
    }

    private fun open(source: Component, id: String) {
        val settings = Settings.KEY.getData(DataManager.getInstance().getDataContext(source)) ?: return
        settings.find(id)?.let(settings::select)
    }

    override fun disposeUIResources() { disposed = true; panel = null }

    companion object { const val ID = "dev.prostacked.settings" }
}
