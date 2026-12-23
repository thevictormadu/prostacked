package dev.prostacked.core

import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.test.*

class GitHubHttpTest {
    @AfterTest fun reset() = GitHubRateLimits.clear()

    @Test fun `gh -i output is split into status headers and body`() {
        val response = parseGhResponse("HTTP/2.0 200 OK\r\nEtag: \"abc\"\r\nX-Ratelimit-Remaining: 9\r\n\r\n[{\"a\":1}]\n")
        assertEquals(200, response.status)
        assertEquals("\"abc\"", response.headers["etag"])
        assertEquals("[{\"a\":1}]\n", response.body)
        assertEquals(GhResponse(null, emptyMap(), "{}"), parseGhResponse("{}"))
    }

    @Test fun `unchanged GET responses are revalidated with their ETag`() {
        val calls = mutableListOf<List<String>>()
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                calls += arguments
                val headers = "X-Ratelimit-Limit: 5000\nX-Ratelimit-Remaining: 400\nX-Ratelimit-Reset: ${Instant.now().epochSecond + 600}\nX-Ratelimit-Resource: core\n"
                return if (arguments.any { it.startsWith("If-None-Match") }) CommandResult(1, "HTTP/2.0 304 Not Modified\n$headers\n", "gh: HTTP 304")
                else CommandResult(0, "HTTP/2.0 200 OK\nEtag: \"v1\"\n$headers\n{\"login\":\"me\"}", "")
            }
        }
        val api = GitHubGateway(Path.of("."), runner)
        assertEquals("me", api.account())
        assertEquals("me", api.account())
        assertTrue("If-None-Match: \"v1\"" in calls[1])
        assertEquals(400, GitHubRateLimits.low()?.remaining)
    }

    @Test fun `rate limit is low under a tenth of the allowance until it resets`() {
        val reset = Instant.now().plusSeconds(60)
        assertFalse(RateLimit("core", 5000, 500, reset).low)
        assertTrue(RateLimit("core", 5000, 499, reset).low)
        GitHubRateLimits.record(mapOf("x-ratelimit-limit" to "5000", "x-ratelimit-remaining" to "10", "x-ratelimit-reset" to "${reset.epochSecond}"))
        assertNotNull(GitHubRateLimits.low())
        assertNull(GitHubRateLimits.low(reset.plusSeconds(1)))
    }
}
