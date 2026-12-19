package dev.prostacked.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

internal fun ProcessRunner.providerInstalled(provider: AiProvider) =
    runCatching { executable(provider.executable) }.isSuccess

internal fun modelIds(provider: AiProvider, result: JsonObject): List<String> {
    val ids = when (provider) {
        AiProvider.CODEX -> result.items("data").filterNot { it.bool("hidden") }.map { it.str("id").ifBlank { it.str("model") } }
        AiProvider.CLAUDE, AiProvider.GEMINI -> emptyList()
        AiProvider.COPILOT -> result.child("models").items("availableModels").map { it.str("modelId") }.ifEmpty {
            result.items("configOptions").firstOrNull { it.str("id") == "model" }
                ?.items("options").orEmpty().map { it.str("value") }
        }
    }
    return ids.filter { it.isNotBlank() && it.length <= 100 && !it.startsWith("-") && it.none(Char::isISOControl) }.distinct()
}

/** Discover models without sending a prompt, project path or review context to the agent. */
internal fun discoverReviewModels(provider: AiProvider, runner: ProcessRunner): List<String> {
    // Claude Code has no model listing; its aliases always resolve to the latest model of each family.
    if (provider == AiProvider.CLAUDE) return CLAUDE_MODEL_ALIASES
    // Gemini CLI aliases follow the newest models available to the signed-in account.
    if (provider == AiProvider.GEMINI) return GEMINI_MODEL_ALIASES
    val codex = provider == AiProvider.CODEX
    val args = if (codex) listOf("app-server") else listOf("--acp", "--no-auto-update", "--disable-builtin-mcps", "--no-custom-instructions")
    val dir = Files.createTempDirectory("prostacked-models-")
    try {
        val builder = runner.cliBuilder(dir, listOf(provider.executable) + args)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
        val process = builder.start()
        CompletableFuture.delayedExecutor(12, TimeUnit.SECONDS).execute { if (process.isAlive) process.destroyForcibly() }
        try {
            val input = process.inputStream.bufferedReader()
            val output = process.outputStream.bufferedWriter()
            var id = 0
            fun request(method: String, params: JsonObject): JsonObject {
                val message = objectOf("jsonrpc" to "2.0", "id" to ++id, "method" to method, "params" to params)
                output.write(message.toString() + "\n")
                output.flush()
                while (true) {
                    val line = input.readLine() ?: error("Model discovery closed")
                    val response = runCatching { JsonParser.parseString(line).asJsonObject }.getOrNull() ?: continue
                    if (response.str("id") == id.toString() && !response.has("method")) return response.getAsJsonObject("result") ?: error("Model discovery failed")
                }
            }
            val client = objectOf("name" to "prostacked", "version" to "0.3.0")
            if (!codex) {
                request("initialize", objectOf("protocolVersion" to 1, "clientCapabilities" to objectOf(), "clientInfo" to client))
                return modelIds(provider, request("session/new", objectOf("cwd" to dir.toString(), "mcpServers" to emptyList<String>())))
            }
            request("initialize", objectOf("clientInfo" to client))
            output.write("""{"jsonrpc":"2.0","method":"initialized","params":{}}""" + "\n")
            val models = mutableListOf<String>()
            var cursor = ""
            do {
                val page = request("model/list", if (cursor.isEmpty()) objectOf() else objectOf("cursor" to cursor))
                models += modelIds(provider, page)
                cursor = page.str("nextCursor")
            } while (cursor.isNotEmpty())
            return models.distinct()
        } finally {
            process.destroyForcibly()
        }
    } finally {
        dir.toFile().deleteRecursively()
    }
}

internal val CLAUDE_MODEL_ALIASES = listOf("opus", "sonnet", "haiku")
internal val GEMINI_MODEL_ALIASES = listOf("auto", "pro", "flash", "flash-lite")
