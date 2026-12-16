package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Runs in the terminal's JVM, scoped to one interactive provider and its own receipt. */
internal object FixSession {
    @JvmStatic fun main(args: Array<String>) {
        val receipt = Path.of(args[0])
        val shellCount = args[1].toInt()
        val shell = args.drop(2).take(shellCount)
        try {
            val provider = ProcessBuilder(args.drop(2 + shellCount)).inheritIO().start()
            val cleanup = Thread { stop(provider) }
            Runtime.getRuntime().addShutdownHook(cleanup)
            try {
                while (!provider.waitFor(400, TimeUnit.MILLISECONDS)) {
                    if (terminalFixOutcome(receipt) == "completed") {
                        stop(provider)
                        break
                    }
                }
            } finally {
                Runtime.getRuntime().removeShutdownHook(cleanup)
            }
        } finally {
            Files.writeString(exitMarker(receipt), "")
        }
        // On Unix the outer shell replaces itself with the user's shell using exec.
        if (shell.isNotEmpty()) ProcessBuilder(shell).inheritIO().start().waitFor()
    }

    fun exitMarker(receipt: Path): Path = receipt.resolveSibling("provider-exited")

    private fun stop(provider: Process) {
        if (!provider.isAlive) return
        // npm-based launchers can have a separate native CLI child.
        val children = provider.descendants().toList().asReversed()
        children.forEach { it.destroy() }
        provider.destroy()
        if (!provider.waitFor(2, TimeUnit.SECONDS)) provider.destroyForcibly().waitFor()
        children.filter { it.isAlive }.forEach { it.destroyForcibly() }
    }
}
