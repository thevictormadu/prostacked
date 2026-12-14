package dev.prostacked.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Read a single complete result from the final assistant message, never from tool output. */
internal fun parseStructuredAssistantResult(message: String): JsonObject {
    val text = message.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull()?.let { return it }
    var depth = 0
    var quoted = false
    var escaped = false
    var start = -1
    val objects = mutableListOf<String>()
    text.forEachIndexed { index, char ->
        if (depth == 0) {
            if (char == '{') { start = index; depth = 1 }
        } else if (quoted) {
            if (escaped) escaped = false
            else if (char == '\\') escaped = true
            else if (char == '"') quoted = false
        } else when (char) {
            '"' -> quoted = true
            '{' -> depth++
            '}' -> if (--depth == 0) objects += text.substring(start, index + 1)
        }
    }
    require(depth == 0 && objects.size == 1) { "Expected one complete JSON result" }
    val candidate = objects.single()
    runCatching { JsonParser.parseString(candidate).asJsonObject }.getOrNull()?.let { return it }
    // Markdown punctuation sometimes leaks into JSON strings (for example gradlew\.bat).
    // Leave valid JSON escapes and all unknown escapes untouched; never invent missing data.
    val punctuation = ".*_`~!#()[]{}+-=>|"
    val repaired = buildString {
        var inString = false
        var index = 0
        while (index < candidate.length) {
            val char = candidate[index]
            if (inString && char == '\\' && index + 1 < candidate.length) {
                val next = candidate[index + 1]
                if (next !in punctuation) append(char)
                append(next)
                index += 2
                continue
            }
            if (char == '"') inString = !inString
            append(char)
            index++
        }
    }
    return JsonParser.parseString(repaired).asJsonObject
}
