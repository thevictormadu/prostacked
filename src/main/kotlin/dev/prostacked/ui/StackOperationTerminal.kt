package dev.prostacked.ui

import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.ToolWindowManager
import java.nio.file.Path

/** Shows managed stack command output in the Terminal tool window. */
internal class StackOperationTerminal(private val console: ConsoleView, root: Path, label: String) {
    private var finished = false
    private val printed = mutableMapOf<String, Int>()

    init {
        console.clear()
        append("$label\nRepository: $root\nUse ProStacked’s Cancel action to stop the operation. Closing this tab only closes the output view.")
    }

    @Synchronized fun append(text: String) {
        if (finished) return
        // Closing the output view must not interrupt a Git command.
        runCatching {
            console.print(text.removeSuffix("\r") + "\n", ConsoleViewContentType.NORMAL_OUTPUT)
            // Live output is never filtered. Only reconcile copies in the final report.
            text.lineSequence().forEach { line ->
                val key = line.trim()
                if (key.isNotEmpty()) printed[key] = (printed[key] ?: 0) + 1
            }
        }
    }

    @Synchronized fun finish(feedback: StackOperationFeedback) {
        if (finished) return
        val summary = buildString {
            append(feedback.title)
            for (block in listOf(feedback.detail, feedback.output)) {
                for (line in block.lineSequence()) {
                    val key = line.trim()
                    if (key.isEmpty()) continue
                    val count = printed[key] ?: 0
                    if (count > 0) printed[key] = count - 1
                    else append('\n').append(line)
                }
            }
        }
        finish(summary)
    }

    @Synchronized fun finish(text: String) {
        append("\n$text")
        printed.clear()
        finished = true
    }

    companion object {
        private const val TAB_NAME = "ProStacked · Stacks"
        private val consoleKey = Key.create<ConsoleView>("prostacked.stackOperationConsole")

        fun open(project: Project, root: Path, label: String): StackOperationTerminal? {
            val terminal = ToolWindowManager.getInstance(project).getToolWindow("Terminal") ?: return null
            val manager = terminal.contentManager
            val existing = manager.contents.firstOrNull { it.getUserData(consoleKey) != null }
            val console = existing?.getUserData(consoleKey) ?: TextConsoleBuilderFactory.getInstance()
                .createBuilder(project).apply { setViewer(true) }.console
            val content = existing ?: manager.factory.createContent(console.component, TAB_NAME, false).apply {
                isCloseable = true
                setPreferredFocusableComponent(console.preferredFocusableComponent)
                setDisposer(console)
                putUserData(consoleKey, console)
                manager.addContent(this)
            }
            return StackOperationTerminal(console, root, label).also {
                manager.setSelectedContent(content)
                terminal.activate(null)
            }
        }
    }
}
