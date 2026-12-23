package dev.prostacked.core

import java.time.Instant

/** Output of `gh api -i`: status line and headers, then the body. Output without headers is treated as a bare body. */
internal data class GhResponse(val status: Int?, val headers: Map<String, String>, val body: String)

internal fun parseGhResponse(stdout: String): GhResponse {
    if (!stdout.startsWith("HTTP/")) return GhResponse(null, emptyMap(), stdout)
    val lines = stdout.split('\n')
    val status = lines.first().trim().split(' ').getOrNull(1)?.toIntOrNull()
    val headers = mutableMapOf<String, String>()
    var index = 1
    while (index < lines.size && lines[index].trim().isNotEmpty()) {
        val line = lines[index].trimEnd('\r')
        val colon = line.indexOf(':')
        if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        index++
    }
    return GhResponse(status, headers, lines.drop(index + 1).joinToString("\n"))
}

/** Bodies of recent GET responses keyed by endpoint, so unchanged data can be revalidated with a free 304 response. */
internal class ConditionalCache(private val maxEntries: Int = 300, private val maxBody: Int = 2_000_000) {
    data class Entry(val etag: String, val body: String)
    private val entries = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > maxEntries
    }
    @Synchronized fun get(key: String): Entry? = entries[key]
    @Synchronized fun put(key: String, etag: String, body: String) {
        if (body.length <= maxBody) entries[key] = Entry(etag, body) else entries.remove(key)
    }
    @Synchronized fun clear() = entries.clear()
}

data class RateLimit(val resource: String, val limit: Int, val remaining: Int, val reset: Instant) {
    /** Low means under a tenth of the hourly allowance, so manual work keeps a reserve. */
    val low: Boolean get() = limit > 0 && remaining < maxOf(1, limit / 10)
}

/** Latest GitHub rate-limit headers per resource (core, graphql, search…), shared by every gateway in the IDE. */
object GitHubRateLimits {
    private val latest = java.util.concurrent.ConcurrentHashMap<String, RateLimit>()
    internal val responses = ConditionalCache()

    fun record(headers: Map<String, String>) {
        val limit = headers["x-ratelimit-limit"]?.toIntOrNull() ?: return
        val remaining = headers["x-ratelimit-remaining"]?.toIntOrNull() ?: return
        val reset = headers["x-ratelimit-reset"]?.toLongOrNull()?.let(Instant::ofEpochSecond) ?: return
        val resource = headers["x-ratelimit-resource"] ?: "core"
        latest[resource] = RateLimit(resource, limit, remaining, reset)
    }

    /** The most constrained resource that is low and has not reset yet. */
    fun low(now: Instant = Instant.now()): RateLimit? =
        latest.values.filter { it.low && it.reset.isAfter(now) }.minByOrNull { it.remaining }

    internal fun clear() { latest.clear(); responses.clear() }
}
