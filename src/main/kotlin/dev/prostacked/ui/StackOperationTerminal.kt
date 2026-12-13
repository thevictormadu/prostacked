package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Disposer
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Streams the existing managed operation; never executes the stack command a second time. */
internal class StackOperationTerminal private constructor(private val output: Path, private val done: Path) {
    private lateinit var tab: TerminalToolWindowTab

    @Synchronized fun append(text: String) {
        // Logging cannot interrupt a Git operation, even if the terminal is closed.
        runCatching { Files.writeString(output, text.trimEnd() + "\n", StandardOpenOption.APPEND) }
    }
    @Synchronized fun finish(text: String) {
        append("\n$text")
    }
    private fun stop() { runCatching { Files.writeString(done, "") } }
    private fun begin(root: Path, label: String) {
        // Clear both scrollback and the visible screen before the next operation.
        append("\u001B[3J\u001B[2J\u001B[H$label\nRepository: $root\nUse ProStacked’s Cancel action to stop the operation. Closing this tab only closes the output view.\n")
    }
    private fun focus(project: Project) {
        tab.content.manager?.setSelectedContent(tab.content)
        ToolWindowManager.getInstance(project).getToolWindow("Terminal")?.activate(null)
    }

    companion object {
        private val KEY = Key.create<StackOperationTerminal>("ProStacked.stackTerminal")
        fun open(project: Project, root: Path, label: String): StackOperationTerminal {
            val manager = TerminalToolWindowTabsManager.getInstance(project)
            project.getUserData(KEY)?.let { existing ->
                if (existing.tab in manager.tabs && existing.tab.view.sessionState.value !is TerminalViewSessionState.Terminated) {
                    existing.begin(root, label)
                    existing.focus(project)
                    return existing
                }
                existing.stop()
                if (existing.tab in manager.tabs) manager.closeTab(existing.tab)
            }
            val directory = Files.createTempDirectory("prostacked-operation-")
            val output = Files.createFile(directory.resolve("output.log"))
            val done = directory.resolve("finished")
            val script = directory.resolve(if (SystemInfo.isWindows) "follow.ps1" else "follow.sh")
            // Paths are arguments, not interpolated into shell source.
            Files.writeString(script, if (SystemInfo.isWindows) WINDOWS_FOLLOW else UNIX_FOLLOW)
            listOf(output, done, script, directory).reversed().forEach { it.toFile().deleteOnExit() }
            val command = if (SystemInfo.isWindows) listOf("powershell.exe", "-NoProfile", "-File", script.toString(), output.toString(), done.toString())
                else listOf("/bin/sh", script.toString(), output.toString(), done.toString())
            val log = StackOperationTerminal(output, done)
            log.begin(root, label)
            log.tab = manager.createTabBuilder()
                .workingDirectory(root.toString()).shellCommand(command)
                .processType(TerminalProcessType.NON_SHELL).tabName("ProStacked · Stacks")
                .requestFocus(true).deferSessionStartUntilUiShown(false).closeOnProcessTermination(false)
                .apply { disableAiTerminalRestoration(this) }.createTab()
            project.putUserData(KEY, log)
            Disposer.register(project, com.intellij.openapi.Disposable { log.stop() })
            log.focus(project)
            return log
        }

        internal val UNIX_FOLLOW = """
            offset=0
            while :; do
              finished=0
              [ -f "${'$'}2" ] && finished=1
              size=${'$'}(wc -c < "${'$'}1")
              if [ "${'$'}size" -gt "${'$'}offset" ]; then
                dd if="${'$'}1" bs=1 skip="${'$'}offset" count="${'$'}((size-offset))" 2>/dev/null
                offset=${'$'}size
              fi
              [ "${'$'}finished" -eq 1 ] && exit 0
              sleep 0.2
            done
        """.trimIndent()
        private val WINDOWS_FOLLOW = """
            param([string]${'$'}LogPath, [string]${'$'}DonePath)
            ${'$'}offset = 0
            while (${'$'}true) {
                ${'$'}finished = Test-Path -LiteralPath ${'$'}DonePath
                ${'$'}text = [System.IO.File]::ReadAllText(${'$'}LogPath)
                if (${'$'}text.Length -gt ${'$'}offset) {
                    [Console]::Write(${'$'}text.Substring(${'$'}offset))
                    ${'$'}offset = ${'$'}text.Length
                }
                if (${'$'}finished) { exit 0 }
                Start-Sleep -Milliseconds 200
            }
        """.trimIndent()
    }
}
