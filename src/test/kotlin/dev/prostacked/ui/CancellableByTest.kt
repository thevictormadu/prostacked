package dev.prostacked.ui

import dev.prostacked.core.Cancellation
import kotlinx.coroutines.*
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class CancellableByTest {
    @Test fun `cancelling the coroutine stops blocking work that polls the token`() = runBlocking {
        val token = Cancellation()
        val started = CountDownLatch(1)
        val job = launch(Dispatchers.IO) {
            cancellableBy(token) {
                started.countDown()
                while (true) { token.check(); Thread.sleep(10) }
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        withTimeout(5_000) { job.cancelAndJoin() }
        assertFailsWith<java.util.concurrent.CancellationException> { token.check() }
    }

    @Test fun `normal completion leaves the token usable`() = runBlocking {
        val token = Cancellation()
        assertEquals(42, withContext(Dispatchers.IO) { cancellableBy(token) { 42 } })
        token.check()
    }
}
