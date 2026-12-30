package dev.prostacked.ui

import com.intellij.execution.configurations.PtyCommandLine
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.JBTerminalSystemSettingsProviderBase
import com.intellij.terminal.JBTerminalWidget
import com.intellij.terminal.pty.PtyProcessTtyConnector
import com.jediterm.terminal.TtyConnector
import dev.prostacked.core.AiTerminalCommand
import dev.prostacked.core.FixSession
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.Timer

/** Recognize CLI error lines without treating ordinary discussion of error handling as a failure. */
internal fun terminalAiError(text: String): String? = text.lineSequence().map { it.trim().trimStart('✘', '✗', '■', '│').trim() }
    .lastOrNull { line ->
        line.matches(Regex("(?i)^(error:|api error:|authentication failed[: ].*|failed to authenticate[: ].*|unexpected status (?:401|403|429|5\\d\\d).*)" + ".*")) ||
            line.matches(Regex("(?i)^(?:model|the model) .+ (?:not found|does not exist|is not available|is not supported).*$"))
    }?.take(2000)

/**
 * A real interactive terminal process: arguments are passed directly, never interpolated into a shell.
 * Uses the classic terminal widget, whose API is stable from 2025.1 onwards, inside the Terminal tool window.
 */
internal object AiFixTerminal {
    /**
     * [onWaiting] receives whether the AI seems to need the user and whether the user is already in its terminal.
     */
    fun open(project: Project, command: AiTerminalCommand, onError: (String) -> Unit = {}, onWaiting: (Boolean, Boolean) -> Unit = { _, _ -> },
             onFinished: (String) -> Unit = {}): FixTerminalTab {
        val exitMarker = FixSession.exitMarker(requireNotNull(command.completionFile))
        val window = ToolWindowManager.getInstance(project).getToolWindow("Terminal")
            ?: error("The Terminal tool window is unavailable. Enable the Terminal plugin and retry.")
        val process = PtyCommandLine(fixSessionCommand(command, terminalShell(project)))
            .withConsoleMode(false)
            .withWorkDirectory(command.directory.toFile())
            .withEnvironment(mapOf("TERM" to "xterm-256color"))
            .createProcess()
        val lifetime = Disposer.newDisposable("ProStacked AI terminal")
        val widget = JBTerminalWidget(project, JBTerminalSystemSettingsProviderBase(), lifetime)
        widget.start(ptyConnector(process))
        val manager = window.contentManager
        val content = manager.factory.createContent(widget.component, command.title, false).apply {
            isCloseable = true
            setPreferredFocusableComponent(widget.preferredFocusableComponent)
            setDisposer(lifetime)
        }
        manager.addContent(content)
        manager.setSelectedContent(content, true)
        var finished = false
        fun finish(outcome: String) {
            if (finished) return
            finished = true
            onFinished(outcome)
        }
        val reported = mutableSetOf<String>()
        val attention = TerminalAttention()
        val timer = Timer(400) { event ->
            if (!finished && !project.isDisposed) {
                val text = widget.text.takeLast(8000)
                terminalAiError(text)?.takeIf { reported.add(it) }?.let(onError)
                val outcome = dev.prostacked.core.terminalFixOutcome(command.completionFile)
                if (outcome == "failed" || Files.exists(exitMarker) || !process.isAlive) finish(outcome ?: "closed")
                else if (attention.observe(System.nanoTime() / 1_000_000, text, widget.terminalPanel.windowTitle.orEmpty()))
                    onWaiting(attention.waiting, com.intellij.util.ui.UIUtil.isFocusAncestor(widget.component))
            }
            if (finished) (event.source as Timer).stop()
        }.apply { isRepeats = true }
        Disposer.register(lifetime, Disposable {
            timer.stop()
            if (process.isAlive) process.destroy()
            if (!project.isDisposed) finish("closed")
        })
        timer.start()
        window.activate(null)
        return object : FixTerminalTab {
            override val open get() = !project.isDisposed && manager.getIndexOfContent(content) >= 0
            override fun show() { if (open) window.activate { if (open) manager.setSelectedContent(content, true) } }
        }
    }
}

internal interface FixTerminalTab {
    val open: Boolean
    fun show()
}

/** The connector's constructor takes a PtyProcess on 2025.x and a Process on 2026.x; both accept this instance. */
// The constructor takes PtyProcess up to 2025.3 and Process from 2026.1. PtyCommandLine falls back to a
// plain process when the PTY cannot start; then only the generic connector applies on older platforms.
internal fun ptyConnectorConstructor(process: Process): java.lang.reflect.Constructor<*>? =
    PtyProcessTtyConnector::class.java.constructors.firstOrNull { constructor ->
        constructor.parameterCount == 2 && constructor.parameterTypes[1] == java.nio.charset.Charset::class.java &&
            constructor.parameterTypes[0].isInstance(process)
    }

internal fun ptyConnector(process: Process): TtyConnector =
    ptyConnectorConstructor(process)?.newInstance(process, StandardCharsets.UTF_8) as TtyConnector?
        ?: object : com.jediterm.terminal.ProcessTtyConnector(process, StandardCharsets.UTF_8) {
            override fun getName() = "ProStacked AI fix"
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
