package dev.prostacked.core

import org.junit.jupiter.api.Test
import kotlin.test.*

class PickerCacheTest {
    @Test fun `fresh reads reuse results and expired failures preserve the last list`() {
        var now = 0L
        var calls = 0
        val cache = PickerCache<String, List<String>>(100) { now }
        fun load() = cache.getOrLoad("repo:account") { calls++; listOf("alice") }
        assertEquals(listOf("alice"), load()); load(); assertEquals(1, calls)
        now = 100
        assertFalse(cache.fresh("repo:account"))
        assertFails { cache.getOrLoad("repo:account") { error("offline") } }
        assertEquals(listOf("alice"), cache.peek("repo:account"))
        load(); assertEquals(2, calls)
        assertNull(cache.peek("other:account"))
        cache.clear(); assertNull(cache.peek("repo:account"))
    }
    @Test fun `manual invalidation prevents an older fetch from repopulating the cache`() {
        val cache = PickerCache<String, String>(1000)
        cache.getOrLoad("key") { cache.clear(); "outdated" }
        assertNull(cache.peek("key"))
    }
}
