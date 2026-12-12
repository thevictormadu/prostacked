package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import dev.prostacked.core.AiTerminalCommand
import org.jetbrains.plugins.terminal.startup.TerminalProcessType

/** A real interactive terminal process: arguments are passed directly, never interpolated into a shell. */
internal object AiFixTerminal {
    fun open(project: Project, command: AiTerminalCommand) {
        TerminalToolWindowTabsManager.getInstance(project).createTabBuilder()
            .workingDirectory(command.directory.toString())
            .shellCommand(command.arguments)
            .processType(TerminalProcessType.NON_SHELL)
            .tabName(command.title)
            .requestFocus(true).deferSessionStartUntilUiShown(false)
            .closeOnProcessTermination(false)
            .apply {
                // Optional on newer IDEs; the minimum supported Rider SDK has no such method.
                javaClass.methods.firstOrNull {
                    it.name == "restoreOnProjectReopen" && it.parameterTypes.toList() == listOf(java.lang.Boolean.TYPE)
                }?.invoke(this, false)
            }
            .createTab()
        ToolWindowManager.getInstance(project).getToolWindow("Terminal")?.activate(null)
    }
}
