package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.execution.ParametersListUtil
import org.jetbrains.plugins.terminal.TerminalProjectOptionsProvider

internal fun terminalShell(project: Project): List<String> {
    val configured = TerminalProjectOptionsProvider.getInstance(project).shellPath
    return ParametersListUtil.parse(configured).ifEmpty {
        listOf(if (SystemInfo.isWindows) "powershell.exe" else System.getenv("SHELL") ?: "/bin/sh")
    }
}

/** Pass the shell and command as separate argv entries. Only argument counts enter the script. */
internal fun unixInteractiveAiCommand(command: List<String>, shell: List<String>): List<String> {
    require(shell.isNotEmpty() && command.isNotEmpty())
    val script = """
        run_command() {
            shift ${shell.size}
            "$@"
        }
        tty_state=$(stty -g 2>/dev/null)
        run_command "$@"
        if [ -n "${'$'}tty_state" ]; then
            stty "${'$'}tty_state"
            printf '\033[?1049l\033[?2004l\033[?1000l\033[?1002l\033[?1006l\033[?25h\n'
        fi
        exec ${shell.indices.joinToString(" ") { positionalArgument(it + 1) }}
    """.trimIndent()
    return listOf("/bin/sh", "-c", script, "prostacked") + shell + command
}

private fun positionalArgument(index: Int) = "\"\${$index}\""
