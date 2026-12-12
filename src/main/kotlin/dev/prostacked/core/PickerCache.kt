package dev.prostacked.core

/** Project-owned, bounded cache. Failed loads never replace a successful entry. */
class PickerCache<K, V>(private val ttlMillis: Long, private val now: () -> Long = System::currentTimeMillis) {
    private data class Entry<V>(val value: V, val saved: Long)
    private val entries = LinkedHashMap<K, Entry<V>>()
    private var generation = 0L
    @Synchronized fun peek(key: K): V? = entries[key]?.value
    @Synchronized fun fresh(key: K): Boolean = entries[key]?.let { now() - it.saved < ttlMillis } == true
    @Synchronized fun put(key: K, value: V) {
        entries[key] = Entry(value, now())
        while (entries.size > 128) entries.remove(entries.keys.first())
    }
    fun getOrLoad(key: K, load: () -> V): V {
        val started = synchronized(this) {
            if (fresh(key)) return entries.getValue(key).value
            generation
        }
        // Never hold the cache lock across network I/O: UI reads and Refresh must stay instant.
        return load().also { value -> synchronized(this) {
            if (generation == started) put(key, value)
        } }
    }
    @Synchronized fun clear() { generation++; entries.clear() }
}
