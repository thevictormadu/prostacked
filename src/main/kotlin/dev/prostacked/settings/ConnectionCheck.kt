package dev.prostacked.settings

import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.AiProvider
import dev.prostacked.core.ProcessRunner
import java.nio.file.Path
import java.time.Duration
import javax.swing.JPanel

internal data class ConnectionResult(val label: String, val ready: Boolean, val detail: String, val optional: Boolean = false)

/** Runs each tool once; optional capabilities never make manual review look broken. */
internal fun checkConnection(runner: ProcessRunner, root: Path, repository: Boolean, provider: AiProvider?): List<ConnectionResult> {
    fun check(label: String, optional: Boolean, hint: String, vararg args: String): ConnectionResult {
        val result = runCatching { runner.run(root, args.toList(), timeout = Duration.ofSeconds(20)) }.getOrNull()
        val ready = result?.code == 0
        val detail = when {
            !ready -> hint
            label == "Stacks" -> "gh-stack extension installed"
            else -> result.stdout.lineSequence().firstOrNull().orEmpty().trim().take(150)
        }
        return ConnectionResult(label, ready, detail, optional)
    }
    return listOfNotNull(
        check("Git", false, "Not found. Install Git or set its path above.", "git", "--version"),
        check("GitHub CLI", false, "Not found. Install GitHub CLI or set its path above.", "gh", "--version"),
        check("GitHub account", false, "Not signed in. Run gh auth login in a terminal.", "gh", "api", "user", "--jq", ".login"),
        if (repository) check("Repository", false, "Check repository access and its GitHub remote.",
            "gh", "repo", "view", "--json", "nameWithOwner", "--jq", ".nameWithOwner") else null,
        check("Stacks", true, "Optional. Install with gh extension install github/gh-stack.", "gh", "stack", "--help"),
        provider?.let { check(it.label, true, "Optional. Install ${it.label} or set its path under AI Provider.", it.executable, "--version") }
            ?: ConnectionResult("AI", false, "Off. Choose a provider under AI Provider to turn on AI features.", optional = true),
    )
}

/** Native status rows: a check mark for ready tools, a warning for required gaps, information for optional ones. */
internal class ConnectionResultsPanel : JPanel(VerticalLayout(JBUI.scale(4))) {
    init { isOpaque = false; isVisible = false }
    fun show(results: List<ConnectionResult>) {
        removeAll()
        results.forEach { result ->
            add(JBLabel("${result.label}: ${result.detail}", when {
                result.ready -> AllIcons.General.InspectionsOK
                result.optional -> AllIcons.General.Information
                else -> AllIcons.General.Warning
            }, JBLabel.LEADING))
        }
        isVisible = results.isNotEmpty()
        revalidate(); repaint()
    }
}
