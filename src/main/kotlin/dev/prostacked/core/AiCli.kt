package dev.prostacked.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Path
import java.time.Duration

enum class AiProvider(val label: String, val executable: String, val installUrl: String) {
    COPILOT("Copilot", "copilot", "https://docs.github.com/en/copilot/how-tos/copilot-cli/install-copilot-cli"),
    CODEX("Codex", "codex", "https://developers.openai.com/codex/cli")
}

internal class AiCli(private val provider: AiProvider, private val runner: ProcessRunner, private val root: Path,
                     private val options: CopilotOptions, private val attachments: List<ReviewAttachment>?,
                     private val referencePaths: List<Path> = emptyList()) {
    var usedContextRecovery = false; private set
    fun call(prompt: String, cancel: Cancellation, progress: (String) -> Unit): JsonObject =
        call(prompt, cancel, progress, assessmentOnly = false)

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
        } else when (provider) {
            AiProvider.COPILOT -> listOf("copilot", "--output-format", "json", "--no-ask-user", "--no-auto-update",
                "--no-custom-instructions", "--available-tools", "view,grep,glob,bash", "--allow-tool", "read") +
                listOf("status", "diff", "show", "log", "rev-parse", "ls-files", "merge-base").flatMap {
                    listOf("--allow-tool", "shell(git $it)")
                } + listOf("--deny-tool", "write") +
                (referencePaths + attachments.orEmpty().map { it.path }).mapNotNull { it.toAbsolutePath().parent }.distinct()
                    .flatMap { listOf("--add-dir", it.toString()) } +
                attachments.orEmpty().filter { it.text == null }.flatMap { listOf("--attachment", it.path.toString()) }
            AiProvider.CODEX -> listOf("codex", "-a", "never", "exec", "--sandbox", "read-only", "--json", "--ephemeral",
                "-c", "project_doc_max_bytes=0") + attachments.orEmpty().flatMap(::codexImageArguments)
        }
        val args = baseArgs + (if (options.model.isBlank()) emptyList() else listOf("--model", options.model.trim()))
        fun execute(arguments: List<String>, input: String) = runner.run(root, arguments, input = input, cancellation = cancel,
            timeout = Duration.ofMinutes(options.timeoutMinutes.toLong()), onLine = { line ->
                val event = runCatching { JsonParser.parseString(line).obj() }.getOrNull()
                event?.let(::aiProgressDescription)?.let { progress("${provider.label} · $it") }
            })
        var result = execute(args, prompt)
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
    if (event.str("type") !in setOf("error", "turn.failed", "session.error")) return@mapNotNull null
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
    val message = messages.lastOrNull { it.str("type") == "item.completed" && it.child("item").str("type") == "agent_message" }
        ?.child("item")?.str("text") ?: output
    val text = message.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    return runCatching { JsonParser.parseString(text).obj() }.getOrElse {
        error("Codex did not return a valid review result. ${message.take(1000)}")
    }
}

internal fun isAiContextLimit(message: String): Boolean = listOf(
    "exceeds the model's prompt budget", "context_length_exceeded", "maximum context length", "context window exceeded"
).any { message.contains(it, ignoreCase = true) }
