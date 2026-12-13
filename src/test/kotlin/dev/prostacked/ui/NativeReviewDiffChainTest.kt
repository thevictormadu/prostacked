package dev.prostacked.ui

import com.intellij.diff.chains.DiffRequestProducerException
import com.intellij.diff.requests.MessageDiffRequest
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.UserDataHolderBase
import dev.prostacked.core.ChangedFile
import org.junit.jupiter.api.Test
import kotlin.test.*

class NativeReviewDiffChainTest {
    private fun indicator(): ProgressIndicator {
        var cancelled = false
        return java.lang.reflect.Proxy.newProxyInstance(ProgressIndicator::class.java.classLoader,
            arrayOf(ProgressIndicator::class.java)) { _, method, _ ->
            when (method.name) {
                "cancel" -> { cancelled = true; null }
                "isCanceled" -> cancelled
                "checkCanceled" -> { if (cancelled) throw ProcessCanceledException(); null }
                else -> null
            }
        } as ProgressIndicator
    }
    private fun file(path: String, status: String = "modified") = ChangedFile(path, null, status, 1, 1, "")
    @Test fun `native chain loads only the requested file and preserves selection and file metadata`() {
        val files = listOf(file("z.kt", "removed"), file("a.kt", "added"), file("m.kt", "renamed"))
        val loaded = mutableListOf<ChangedFile>()
        val chain = reviewDiffChain(files, "m.kt") { file, _ ->
            loaded.add(file); MessageDiffRequest(file.path, "Test content")
        }
        assertEquals(listOf("a.kt", "m.kt", "z.kt"), chain.requests.map { it.name })
        assertEquals(1, chain.index)
        assertTrue(loaded.isEmpty(), "Constructing the chain must not fetch all file contents")
        chain.requests[chain.index].process(UserDataHolderBase(), indicator())
        assertEquals(listOf(files.last()), loaded)
        assertEquals(0, reviewDiffChain(files, "removed-from-pr") { _, _ -> error("Not loaded") }.index)
    }
    @Test fun `cancelled loads do not return obsolete results and failures remain retryable`() {
        val file = file("a.kt")
        val cancelled = indicator().apply { cancel() }
        val producer = ReviewDiffRequestProducer(file) { error("Must not load when cancelled") }
        assertFailsWith<ProcessCanceledException> { producer.process(UserDataHolderBase(), cancelled) }
        val duringLoad = ReviewDiffRequestProducer(file) { indicator ->
            indicator.cancel(); MessageDiffRequest("old", "obsolete")
        }
        assertFailsWith<ProcessCanceledException> { duringLoad.process(UserDataHolderBase(), indicator()) }
        var attempts = 0
        val retryable = ReviewDiffRequestProducer(file) {
            if (++attempts == 1) error("Offline")
            MessageDiffRequest("loaded", "cached")
        }
        val error = assertFailsWith<DiffRequestProducerException> { retryable.process(UserDataHolderBase(), indicator()) }
        assertTrue(error.message!!.contains("a.kt"))
        assertEquals("loaded", retryable.process(UserDataHolderBase(), indicator()).title)
    }
}
