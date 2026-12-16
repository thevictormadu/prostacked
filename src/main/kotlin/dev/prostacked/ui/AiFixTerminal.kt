package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabBuilder
import dev.prostacked.core.AiTerminalCommand
import dev.prostacked.core.FixSession
import java.io.File
import java.nio.file.Path
import java.nio.file.Files
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import com.intellij.openapi.util.Disposer
import javax.swing.Timer

/** Recognize CLI error lines without treating ordinary discussion of error handling as a failure. */
internal fun terminalAiError(text: String): String? = text.lineSequence().map { it.trim().trimStart('✘', '✗', '■', '│').trim() }
    .lastOrNull { line ->
        line.matches(Regex("(?i)^(error:|api error:|authentication failed[: ].*|failed to authenticate[: ].*|unexpected status (?:401|403|429|5\\d\\d).*)" + ".*")) ||
            line.matches(Regex("(?i)^(?:model|the model) .+ (?:not found|does not exist|is not available|is not supported).*$"))
    }?.take(2000)

/** A real interactive terminal process: arguments are passed directly, never interpolated into a shell. */
internal object AiFixTerminal {
    fun open(project: Project, command: AiTerminalCommand, onError: (String) -> Unit = {}, onFinished: (String) -> Unit = {}) {
        val exitMarker = FixSession.exitMarker(requireNotNull(command.completionFile))
        val tab = TerminalToolWindowTabsManager.getInstance(project).createTabBuilder()
            .workingDirectory(command.directory.toString())
            .shellCommand(fixSessionCommand(command, terminalShell(project)))
            .processType(TerminalProcessType.NON_SHELL)
            .tabName(command.title)
            .requestFocus(true).deferSessionStartUntilUiShown(false)
            .closeOnProcessTermination(false)
            .apply {
                // Optional on newer IDEs; the minimum supported Rider SDK has no such method.
                disableAiTerminalRestoration(this)
            }
            .createTab()
        val lifetime = Disposer.newDisposable("ProStacked AI terminal feedback")
        Disposer.register(tab.content, lifetime)
        var finished = false
        fun finish(outcome: String) {
            if (finished) return
            finished = true
            onFinished(outcome)
        }
        val reported = mutableSetOf<String>()
        val models = listOf(tab.view.outputModels.regular, tab.view.outputModels.alternative)
        val timer = Timer(400) { event ->
            if (!finished && !project.isDisposed) models.forEach { model ->
                val text = model.takeSnapshot().let { it.getText(it.startOffset, it.endOffset).toString().takeLast(8000) }
                terminalAiError(text)?.takeIf { reported.add(it) }?.let(onError)
            }
            if (!finished && !project.isDisposed) {
                val outcome = dev.prostacked.core.terminalFixOutcome(command.completionFile)
                val exited = Files.exists(exitMarker)
                if (outcome == "failed" || exited) finish(outcome ?: "closed")
                else if (tab.view.sessionState.value is com.intellij.terminal.frontend.view.TerminalViewSessionState.Terminated) finish(outcome ?: "closed")
            }
            if (finished) (event.source as Timer).stop()
        }.apply { isRepeats = true }
        Disposer.register(lifetime, com.intellij.openapi.Disposable { timer.stop(); if (!project.isDisposed) finish("closed") })
        timer.start()
        ToolWindowManager.getInstance(project).getToolWindow("Terminal")?.activate(null)
    }
}

/** Reflect on the public API: the concrete builder can be a package-private IDE class. */
internal fun disableAiTerminalRestoration(builder: TerminalToolWindowTabBuilder) {
    TerminalToolWindowTabBuilder::class.java.methods.firstOrNull {
        it.name == "restoreOnProjectReopen" && it.parameterTypes.toList() == listOf(java.lang.Boolean.TYPE)
    }?.invoke(builder, false)
}

internal fun fixSessionCommand(command: AiTerminalCommand, shell: List<String>): List<String> {
    val receipt = requireNotNull(command.completionFile)
    val windows = com.intellij.openapi.util.SystemInfo.isWindows
    val java = Path.of(System.getProperty("java.home"), "bin", if (windows) "java.exe" else "java")
    val classpath = listOf(FixSession::class.java, Unit::class.java, com.google.gson.JsonParser::class.java)
        .map { com.intellij.util.PathUtil.getJarPathForClass(it) }.distinct().joinToString(File.pathSeparator)
    val launcher = listOf(java.toString(), "-cp", classpath, FixSession::class.java.name, receipt.toString())
    if (windows) return launcher + shell.size.toString() + shell + command.arguments
    return unixInteractiveAiCommand(launcher + "0" + command.arguments, shell)
}
