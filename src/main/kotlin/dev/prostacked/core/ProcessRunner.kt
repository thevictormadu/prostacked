package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

class Cancellation {
    private val cancelled = AtomicBoolean()
    fun cancel() { cancelled.set(true) }
    fun check() { if (cancelled.get() || Thread.currentThread().isInterrupted) throw CancellationException("Operation cancelled; inspect any partial changes.") }
}
data class CommandResult(val code: Int, val stdout: String, val stderr: String) {
    fun checked(label: String): String {
        check(code == 0) { "$label failed (exit $code).\n${stderr.ifBlank { stdout }.take(2000)}" }
        return stdout
    }
}
open class ProcessRunner(private val executableOverrides: () -> Map<String, String> = { emptyMap() }) {
    private companion object {
        val noProgress: (String) -> Unit = {}
    }
    private val stackLog = ThreadLocal<((String) -> Unit)?>()
    fun <T> withStackLog(listener: (String) -> Unit, work: () -> T): T {
        val previous = stackLog.get()
        stackLog.set(listener)
        return try { work() } finally { stackLog.set(previous) }
    }
    private val extraPaths = listOf("/opt/homebrew/bin", "/usr/local/bin", "${System.getProperty("user.home")}/.local/bin", "/usr/bin", "/bin")
    fun executable(name: String): String {
        val override = executableOverrides()[name]?.trim().orEmpty()
        if (override.isNotBlank()) {
            val expanded = if (override.startsWith("~/")) System.getProperty("user.home") + override.drop(1) else override
            val path = Path.of(expanded)
            require(path.isAbsolute && Files.isRegularFile(path) && Files.isExecutable(path)) {
                "Configured $name path is not an executable file. Update Settings > Tools > ProStacked."
            }
            return path.toString()
        }
        if (name.contains('/')) return name
        val paths = System.getenv("PATH").orEmpty().split(java.io.File.pathSeparator) + extraPaths
        return paths.asSequence().map { Path.of(it, name) }.firstOrNull { Files.isExecutable(it) }?.toString()
            ?: error("$name was not found. Install it and sign in, then refresh ProStacked.")
    }
    internal fun cliBuilder(root: Path, arguments: List<String>): ProcessBuilder {
        val builder = ProcessBuilder(listOf(executable(arguments.first())) + arguments.drop(1)).directory(root.toFile())
        builder.environment()["PATH"] = (System.getenv("PATH").orEmpty().split(java.io.File.pathSeparator) + extraPaths).distinct().joinToString(java.io.File.pathSeparator)
        return builder
    }
    open fun run(root: Path, arguments: List<String>, input: String? = null,
                 cancellation: Cancellation = Cancellation(), timeout: Duration = Duration.ofMinutes(3),
                 onLine: (String) -> Unit = noProgress): CommandResult {
        cancellation.check()
        require(arguments.isNotEmpty())
        // Stack operations with a progress callback already echo their own commands.
        // Only mirror otherwise silent mutations, never plumbing output, API bodies or stdin.
        val log = stackLog.get()
        val mirror = log != null && onLine === noProgress && when (arguments.first()) {
            "git" -> arguments.getOrNull(1) in setOf("switch", "checkout", "push", "fetch", "update-ref", "cherry-pick", "rebase", "reset") ||
                (arguments.getOrNull(1) == "worktree" && arguments.getOrNull(2) in setOf("add", "remove"))
            "gh" -> arguments.getOrNull(1) in setOf("stack", "pr") && arguments.getOrNull(2) == "checkout"
            else -> false
        }
        if (mirror) log(displayStackCommand(arguments))
        val builder = cliBuilder(root, arguments)
        builder.environment().putAll(mapOf("GH_PROMPT_DISABLED" to "1", "GH_PAGER" to "cat", "GIT_TERMINAL_PROMPT" to "0", "NO_COLOR" to "1"))
        val process = builder.start()
        val pool = Executors.newFixedThreadPool(3) { r -> Thread(r, "ProStacked process IO").apply { isDaemon = true } }
        fun capture(stream: java.io.InputStream, listener: ((String) -> Unit)?) = pool.submit<String> {
            val output = StringBuilder()
            stream.reader().use { reader ->
                val buffer = CharArray(4096); val pending = StringBuilder()
                while (true) {
                    val count = reader.read(buffer); if (count < 0) break
                    check(output.length + count < 32 * 1024 * 1024) { "Command output exceeded 32 MB. Narrow the operation." }
                    output.append(buffer, 0, count)
                    if (listener != null) {
                        pending.append(buffer, 0, count)
                        var newline = pending.indexOf("\n")
                        while (newline >= 0) { listener(pending.substring(0, newline)); pending.delete(0, newline + 1); newline = pending.indexOf("\n") }
                    }
                }
                if (listener != null && pending.isNotEmpty()) listener(pending.toString())
            }
            output.toString()
        }
        val stdout = capture(process.inputStream, if (mirror) log else onLine)
        val stderr = capture(process.errorStream, log)
        val stdin = pool.submit { process.outputStream.bufferedWriter().use { if (input != null) it.write(input) } }
        try {
            val deadline = System.nanoTime() + timeout.toNanos()
            while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                cancellation.check()
                check(System.nanoTime() < deadline) { "Operation timed out. Refresh before retrying a write." }
                if (stdout.isDone) stdout.get()
                if (stderr.isDone) stderr.get()
            }
            cancellation.check()
            stdin.get(5, TimeUnit.SECONDS)
            return CommandResult(process.exitValue(), stdout.get(5, TimeUnit.SECONDS), stderr.get(5, TimeUnit.SECONDS))
        } finally {
            process.toHandle().descendants().forEach { it.destroy() }
            if (process.isAlive) process.destroyForcibly()
            pool.shutdownNow()
        }
    }
}
