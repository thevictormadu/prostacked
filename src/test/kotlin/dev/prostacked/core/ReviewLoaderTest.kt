package dev.prostacked.core

import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ReviewLoaderTest {
    @Test fun `four independent sections can start together`() {
        val started = CountDownLatch(4)
        ParallelReviewReads(Cancellation()).use { reads ->
            val tasks = (1..4).map { number -> reads.submit { started.countDown(); check(started.await(5, TimeUnit.SECONDS)); number } }
            assertEquals(listOf(1, 2, 3, 4), tasks.map(reads::await))
        }
    }
    @Test fun `cancellation interrupts pending reads and closes their worker`() {
        val cancel = Cancellation(); val started = CountDownLatch(1); val interrupted = CountDownLatch(1)
        ParallelReviewReads(cancel).use { reads ->
            val pending = reads.submit { started.countDown(); try { CountDownLatch(1).await() } finally { interrupted.countDown() } }
            assertTrue(started.await(5, TimeUnit.SECONDS)); cancel.cancel()
            assertFailsWith<CancellationException> { reads.await(pending) }
        }
        assertTrue(interrupted.await(5, TimeUnit.SECONDS))
    }
    private val repo = Repository(Path.of("/tmp/review-test"), "acme", "app")
    private val pr = PullRequest(1, "Test", "", "me", "feature", "main", "head", "base", "open", false, "", "id", repo.slug)
    private fun runner(latestHead: String = "head") = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
            cancellation.check()
            if (arguments.first() == "git") {
                assertEquals(listOf("git", "rev-parse", "HEAD"), arguments, "Published review must leave the working tree alone")
                return CommandResult(0, "unrelated-local-head", "")
            }
            assertEquals(listOf("gh", "api"), arguments.take(2))
            val endpoint = arguments[arguments.indexOf("-X") + 2]
            val body = when {
                endpoint == "graphql" -> """{"data":{"repository":{"pullRequest":{"headRefOid":"head","files":{"nodes":[],"pageInfo":{}},"reviewThreads":{"nodes":[],"pageInfo":{}}}}}}"""
                endpoint.contains("/compare/") -> """{"merge_base_commit":{"sha":"merge-base"}}"""
                endpoint.contains("/check-runs") -> """{"check_runs":[]}"""
                endpoint == "repos/acme/app/pulls/1" -> """{"head":{"sha":"$latestHead","ref":"feature"},"base":{"sha":"base","ref":"main"}}"""
                else -> "[]"
            }
            return CommandResult(0, body, "")
        }
    }
    @Test fun `published snapshot opens on an unrelated local revision and preserves both remote base identities`() {
        val snapshot = ReviewLoader(repo, runner()).load(1, pr)
        assertEquals("merge-base", snapshot.pr.baseSha)
        assertEquals("head", snapshot.pr.headSha)
        assertEquals("unrelated-local-head", snapshot.localHead)
        assertEquals("base", snapshot.publishedBaseSha)
        assertNotNull(snapshot.activity)
    }
    @Test fun `a push during loading is rejected instead of mixing revisions`() {
        val error = assertFailsWith<IllegalStateException> { ReviewLoader(repo, runner("new-head")).load(1, pr) }
        assertContains(error.message!!, "changed while it was loading")
    }
}
