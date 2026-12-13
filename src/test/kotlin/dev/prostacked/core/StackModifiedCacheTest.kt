package dev.prostacked.core

import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class StackModifiedCacheTest {
    @Test fun `refresh keeps unpublished reorder and clears marker when GitHub catches up`() {
        val cache = WorkspaceCache(Path.of("unused"))
        val remote = PrStack(4, "main", listOf(StackLayer("one", 1), StackLayer("two", 2)))
        val local = remote.copy(layers = remote.layers.reversed(), locallyModified = true)
        assertEquals(listOf(local), cache.mergeStacks(listOf(remote), listOf(local)))
        assertEquals(listOf(local), cache.mergeStacks(emptyList(), listOf(local)))
        val published = local.copy(number = 8, locallyModified = false)
        assertEquals(listOf(published), cache.mergeStacks(listOf(published), listOf(local)))
    }
}
