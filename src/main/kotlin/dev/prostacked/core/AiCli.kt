package dev.prostacked.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Path
import java.time.Duration

enum class AiProvider(val label: String, val executable: String, val installUrl: String, val login: String = "$executable login") {
    COPILOT("Copilot", "copilot", "https://docs.github.com/en/copilot/how-tos/copilot-cli/install-copilot-cli"),
    CODEX("Codex", "codex", "https://developers.openai.com/codex/cli"),
    CLAUDE("Claude Code", "claude", "https://code.claude.com/docs/en/setup", "claude auth login"),
    // Gemini CLI has no login command: running it interactively offers Sign in with Google.
    GEMINI("Gemini CLI", "gemini", "https://geminicli.com/docs/get-started/installation", "gemini")
}

/** Git commands AI reviews may run; they only read repository state. */
internal val READ_ONLY_GIT_COMMANDS = listOf("status", "diff", "show", "log", "rev-parse", "ls-files", "merge-base")

/** Claude Code print mode with streamed JSON events, no saved session and no prompts for permission. */
internal fun claudePrintArguments(tools: List<String>, allowed: List<String>): List<String> =
    listOf("claude", "-p", "--output-format", "stream-json", "--verbose", "--no-session-persistence",
        "--safe-mode", "--strict-mcp-config", "--permission-mode", "dontAsk", "--tools", tools.joinToString(",")) +
        (if (allowed.isEmpty()) emptyList() else listOf("--allowed-tools") + allowed)

/**
 * Gemini CLI headless mode in plan (read-only) approval mode, without extensions or MCP servers.
 * The prompt arrives on stdin; Gemini appends the empty -p prompt to it.
 */
internal fun geminiPromptArguments(directories: List<Path>): List<String> =
    listOf("gemini", "--output-format", "stream-json", "--approval-mode", "plan", "--skip-trust",
        "--extensions", "none", "--allowed-mcp-server-names", "none") +
        directories.flatMap { listOf("--include-directories", it.toString()) } + listOf("--prompt", "")

/** Claude Code tool rules matching a command with or without arguments. */
internal fun claudeBashRules(commands: List<String>) = commands.flatMap { listOf("Bash($it)", "Bash($it *)") }

internal class AiCli(private val provider: AiProvider, private val runner: ProcessRunner, private val root: Path,
                     private val options: CopilotOptions, private val attachments: List<ReviewAttachment>?,
                     private val referencePaths: List<Path> = emptyList()) {
    var usedContextRecovery = false; private set
    fun call(prompt: String, cancel: Cancellation, progress: (String) -> Unit): JsonObject =
        call(prompt, cancel, progress, assessmentOnly = false)

    private fun extraDirectories() =
        (referencePaths + attachments.orEmpty().map { it.path }).mapNotNull { it.toAbsolutePath().parent }.distinct()

    private fun fileAttachmentNote() = if (provider != AiProvider.CLAUDE && provider != AiProvider.GEMINI) "" else
        attachments.orEmpty().filter { it.text == null }.joinToString("") { "\nAttached file: ${it.path.toAbsolutePath()} (read it with the Read tool)." }

    fun call(prompt: String, cancel: Cancellation, progress: (String) -> Unit, assessmentOnly: Boolean): JsonObject {
        options.validate()
        require(aiPromptFitsBudget(prompt)) {
            "AI context is too large to send safely. Shorten the attached context or enabled instruction files, or reduce the review batch size. Nothing was sent to the AI provider."
        }
        val baseArgs = if (assessmentOnly) when (provider) {
            AiProvider.COPILOT -> listOf("copilot", "--output-format", "json", "--no-ask-user", "--no-auto-update",
                "--no-custom-instructions", "--disable-builtin-mcps", "--available-tools", "--deny-tool", "read",
                "--deny-tool", "write", "--deny-tool", "shell")
            AiProvider.CODEX -> listOf("codex", "-a", "never", "exec", "--sandbox", "read-only", "--json", "--ephemeral",
                "-c", "project_doc_max_bytes=0", "-c", "features.shell_tool=false")
            AiProvider.CLAUDE -> claudePrintArguments(emptyList(), emptyList())
            AiProvider.GEMINI -> geminiPromptArguments(emptyList())
        } else when (provider) {
            AiProvider.COPILOT -> listOf("copilot", "--output-format", "json", "--no-ask-user", "--no-auto-update",
                "--no-custom-instructions", "--available-tools", "view,grep,glob,bash", "--allow-tool", "read") +
                READ_ONLY_GIT_COMMANDS.flatMap {
                    listOf("--allow-tool", "shell(git $it)")
                } + listOf("--deny-tool", "write") +
                extraDirectories().flatMap { listOf("--add-dir", it.toString()) } +
                attachments.orEmpty().filter { it.text == null }.flatMap { listOf("--attachment", it.path.toString()) }
            AiProvider.CODEX -> listOf("codex", "-a", "never", "exec", "--sandbox", "read-only", "--json", "--ephemeral",
                "-c", "project_doc_max_bytes=0") + attachments.orEmpty().flatMap(::codexImageArguments)
            AiProvider.CLAUDE -> claudePrintArguments(listOf("Read", "Grep", "Glob", "Bash"),
                listOf("Read", "Grep", "Glob") + claudeBashRules(READ_ONLY_GIT_COMMANDS.map { "git $it" })) +
                extraDirectories().flatMap { listOf("--add-dir", it.toString()) }
            AiProvider.GEMINI -> geminiPromptArguments(extraDirectories())
        }
        val args = baseArgs + (if (options.model.isBlank()) emptyList() else listOf("--model", options.model.trim()))
        fun execute(arguments: List<String>, input: String) = runner.run(root, arguments, input = input, cancellation = cancel,
            timeout = Duration.ofMinutes(options.timeoutMinutes.toLong()), onLine = { line ->
                val event = runCatching { JsonParser.parseString(line).obj() }.getOrNull()
                event?.let(::aiProgressDescription)?.let { progress("${provider.label} · $it") }
            })
        var result = execute(args, prompt + fileAttachmentNote())
        if (provider == AiProvider.COPILOT && (result.code != 0 || aiStreamError(result.stdout) != null) && isAiContextLimit(result.stdout + "\n" + result.stderr)) {
            cancel.check()
            progress("Copilot context limit reached; retrying once with a fresh, targeted inspection session…")
            usedContextRecovery = true
            result = execute(args,
                prompt + "\nCONTEXT RECOVERY: Start a fresh targeted inspection. Use filename-only searches first, " +
                    "read at most 100 lines per tool call and inspect only directly relevant code. Never dump whole directories or the complete PR diff. " +
                    "If you cannot gather sufficient evidence within this session, report missing context explicitly. Return the requested JSON.")
        }
        if (result.code != 0) error("${provider.label} failed (exit ${result.code}).\n" +
            (aiStreamError(result.stdout) ?: result.stderr.ifBlank { result.stdout }).take(2000))
        return try {
            parseAiResult(result.stdout, provider)
        } catch (failure: IllegalStateException) {
            throw IllegalStateException("${failure.message}\n\nProvider: ${provider.label}" +
                "\nModel: ${options.model.ifBlank { "CLI default" }}" +
                "\nCLI exit code: ${result.code}" +
                "\nCLI stderr: ${result.stderr.take(2000).ifBlank { "(empty)" }}", failure)
        }
    }
}

/** Provider event names are transport details, not user-facing progress messages. */
internal fun aiProgressDescription(event: JsonObject): String? = when (event.str("type")) {
    "thread.started", "session.start" -> "Starting session…"
    "turn.started", "assistant.turn_start" -> "Thinking…"
    "item.started", "item.updated" -> when (event.getAsJsonObject("item")?.str("type")) {
        "command_execution", "mcp_tool_call", "web_search" -> "Inspecting context…"
        "agent_message" -> "Preparing findings…"
        else -> "Working…"
    }
    "item.completed", "tool.execution_complete" -> "Processing results…"
    "tool.execution_start" -> "Inspecting context…"
    "turn.completed", "assistant.turn_end" -> "Finalizing results…"
    "system" -> if (event.str("subtype") == "init") "Starting session…" else null
    "assistant" -> if (event.child("message").items("content").any { it.str("type") == "tool_use" }) "Inspecting context…" else "Preparing findings…"
    "user" -> "Processing results…"
    "result" -> "Finalizing results…"
    "init" -> "Starting session…"
    "tool_use" -> "Inspecting context…"
    "tool_result" -> "Processing results…"
    "message" -> if (event.str("role") == "assistant") "Preparing findings…" else null
    else -> null
}

// Conservative byte ceiling, not a tokenizer estimate. Leaves room for provider
// instructions, tool definitions and output even for poorly tokenizing source.
internal fun aiPromptFitsBudget(prompt: String): Boolean = prompt.toByteArray(Charsets.UTF_8).size <= 120_000

internal fun codexImageArguments(attachment: ReviewAttachment?): List<String> =
    if (attachment?.text == null && attachment?.name?.substringAfterLast('.')?.lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif"))
        listOf("--image", attachment!!.path.toString()) else emptyList()

internal fun aiStreamError(output: String): String? = output.lineSequence().mapNotNull { line ->
    val event = runCatching { JsonParser.parseString(line).obj() }.getOrNull() ?: return@mapNotNull null
    if (event.str("type") == "result") {
        if (event.str("status") == "error") return@mapNotNull event.child("error").str("message").ifBlank { "Gemini CLI stopped with an error." }
        if (!event.bool("is_error")) return@mapNotNull null
        return@mapNotNull event.str("result").ifBlank { event.get("errors")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }.orEmpty().joinToString("; ") }
            .ifBlank { "Claude Code stopped: ${event.str("subtype")}" }
    }
    if (event.str("type") !in setOf("error", "turn.failed", "session.error")) return@mapNotNull null
    // Gemini CLI also reports warnings as error events.
    if (event.str("severity") == "warning") return@mapNotNull null
    listOf(event.str("message"), event.child("error").str("message"), event.child("data").str("message"))
        .firstOrNull(String::isNotBlank) ?: "The AI provider reported an error: $line"
}.lastOrNull()?.let(::readableAiError)

internal fun readableAiError(value: String): String {
    var message = value
    repeat(3) {
        val data = runCatching { JsonParser.parseString(message).obj() }.getOrNull() ?: return message
        message = listOf(data.child("error").get("message"), data.get("message"))
            .firstOrNull { it?.isJsonPrimitive == true }?.asString ?: return message
    }
    return message
}

internal fun parseAiResult(output: String, provider: AiProvider): JsonObject {
    aiStreamError(output)?.let { error("${provider.label}: $it") }
    if (provider == AiProvider.COPILOT) return CopilotRunner.parseResult(output)
    val messages = output.lineSequence().mapNotNull { runCatching { JsonParser.parseString(it).obj() }.getOrNull() }.toList()
    val message = when (provider) {
        AiProvider.CLAUDE -> messages.lastOrNull { it.str("type") == "result" }?.str("result")
        // Assistant text streams in chunks; the answer is the text after the last tool call.
        AiProvider.GEMINI -> messages.drop(messages.indexOfLast { it.str("type") in setOf("tool_use", "tool_result") } + 1)
            .filter { it.str("type") == "message" && it.str("role") == "assistant" }.joinToString("") { it.str("content") }.ifBlank { null }
        else -> messages.lastOrNull { it.str("type") == "item.completed" && it.child("item").str("type") == "agent_message" }
            ?.child("item")?.str("text")
    } ?: output
    return runCatching { parseStructuredAssistantResult(message) }.getOrElse {
        error("${provider.label} did not return a valid review result. ${message.take(1000)}")
    }
}

internal fun isAiContextLimit(message: String): Boolean = listOf(
    "exceeds the model's prompt budget", "context_length_exceeded", "maximum context length", "context window exceeded",
    "prompt is too long"
).any { message.contains(it, ignoreCase = true) }
