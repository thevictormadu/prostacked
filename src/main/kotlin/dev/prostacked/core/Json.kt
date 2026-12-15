package dev.prostacked.core

import com.google.gson.*
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

val json: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
fun JsonElement.obj(): JsonObject = asJsonObject
fun JsonObject.str(key: String): String = get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
fun JsonObject.int(key: String): Int = get(key)?.takeUnless { it.isJsonNull }?.asInt ?: 0
fun JsonObject.long(key: String): Long = get(key)?.takeUnless { it.isJsonNull }?.asLong ?: 0
fun JsonObject.bool(key: String): Boolean = get(key)?.takeUnless { it.isJsonNull }?.asBoolean ?: false
fun JsonObject.child(key: String): JsonObject = get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
fun JsonObject.items(key: String): List<JsonObject> = get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }.orEmpty()
fun objectOf(vararg values: Pair<String, Any?>): JsonObject = json.toJsonTree(mapOf(*values)).asJsonObject

/** Readers should only see a complete JSON document, even across IDE windows. */
internal fun writeJsonAtomically(path: Path, value: Any, durable: Boolean = false) {
    Files.createDirectories(path.parent)
    val temp = Files.createTempFile(path.parent, "prostacked-", ".tmp")
    try {
        Files.newBufferedWriter(temp).use { json.toJson(value, it) }
        if (durable) FileChannel.open(temp, StandardOpenOption.WRITE).use { it.force(true) }
        try {
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING)
        }
    } finally {
        Files.deleteIfExists(temp)
    }
}
