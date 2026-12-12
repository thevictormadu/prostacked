package dev.prostacked.core

import com.google.gson.*

val json: Gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
fun JsonElement.obj(): JsonObject = asJsonObject
fun JsonObject.str(key: String): String = get(key)?.takeUnless { it.isJsonNull }?.asString.orEmpty()
fun JsonObject.int(key: String): Int = get(key)?.takeUnless { it.isJsonNull }?.asInt ?: 0
fun JsonObject.long(key: String): Long = get(key)?.takeUnless { it.isJsonNull }?.asLong ?: 0
fun JsonObject.bool(key: String): Boolean = get(key)?.takeUnless { it.isJsonNull }?.asBoolean ?: false
fun JsonObject.child(key: String): JsonObject = get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
fun JsonObject.items(key: String): List<JsonObject> = get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { it.takeIf { e -> e.isJsonObject }?.asJsonObject }.orEmpty()
fun objectOf(vararg values: Pair<String, Any?>): JsonObject = json.toJsonTree(mapOf(*values)).asJsonObject
