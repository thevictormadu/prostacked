package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabBuilder
import dev.prostacked.core.AiTerminalCommand
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import com.intellij.openapi.util.Disposer
import org.jetbrains.plugins.terminal.view.TerminalOutputModelListener
import org.jetbrains.plugins.terminal.view.TerminalContentChangeEvent
import javax.swing.SwingUtilities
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
        val tab = TerminalToolWindowTabsManager.getInstance(project).createTabBuilder()
            .workingDirectory(command.directory.toString())
            .shellCommand(command.arguments)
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
            if (!project.isDisposed && !Disposer.isDisposed(lifetime)) models.forEach { model ->
                val text = model.takeSnapshot().let { it.getText(it.startOffset, it.endOffset).toString().takeLast(8000) }
                terminalAiError(text)?.takeIf { reported.add(it) }?.let(onError)
            }
            if (!finished && !project.isDisposed) {
                val outcome = dev.prostacked.core.terminalFixOutcome(command.completionFile)
                if (outcome != null) finish(outcome)
                else if (tab.view.sessionState.value is com.intellij.terminal.frontend.view.TerminalViewSessionState.Terminated) finish("closed")
            }
            if (finished) (event.source as Timer).stop()
        }.apply { isRepeats = true }
        Disposer.register(lifetime, com.intellij.openapi.Disposable { timer.stop(); if (!project.isDisposed) finish("closed") })
        val listener = object : TerminalOutputModelListener {
            override fun afterContentChanged(event: TerminalContentChangeEvent) {
                SwingUtilities.invokeLater { if (!finished && !Disposer.isDisposed(lifetime) && !timer.isRunning) timer.start() }
            }
        }
        models.forEach { it.addListener(lifetime, listener) }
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
