package dev.prostacked.ui

import com.intellij.execution.configurations.PtyCommandLine
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.JBTerminalSystemSettingsProviderBase
import com.intellij.terminal.JBTerminalWidget
import dev.prostacked.core.ProcessRunner
import java.nio.file.Path

/** Runs the interactive `gh auth login` in a Terminal tab, then calls [signedIn] if it succeeds. */
internal object SetupTerminal {
    fun signIn(project: Project, directory: Path, runner: ProcessRunner, signedIn: () -> Unit = {}) {
        val window = ToolWindowManager.getInstance(project).getToolWindow("Terminal")
            ?: error("The Terminal tool window is unavailable. Run gh auth login in a terminal, then refresh ProStacked.")
        val process = PtyCommandLine(listOf(runner.executable("gh"), "auth", "login", "--hostname", "github.com"))
            .withConsoleMode(false)
            .withWorkDirectory(directory.toFile())
            .withEnvironment(mapOf("TERM" to "xterm-256color"))
            .createProcess()
        val lifetime = Disposer.newDisposable("ProStacked gh sign-in")
        val widget = JBTerminalWidget(project, JBTerminalSystemSettingsProviderBase(), lifetime)
        widget.start(ptyConnector(process))
        val manager = window.contentManager
        val content = manager.factory.createContent(widget.component, "GitHub sign-in", false).apply {
            isCloseable = true
            setPreferredFocusableComponent(widget.preferredFocusableComponent)
            setDisposer(lifetime)
        }
        Disposer.register(lifetime) { if (process.isAlive) process.destroy() }
        manager.addContent(content)
        manager.setSelectedContent(content, true)
        window.activate(null)
        process.onExit().thenAccept { finished ->
            if (finished.exitValue() == 0) ApplicationManager.getApplication().invokeLater({ signedIn() }, { project.isDisposed })
        }
    }
}
