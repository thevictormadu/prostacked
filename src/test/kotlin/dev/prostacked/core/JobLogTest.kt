package dev.prostacked.core

import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class JobLogTest {
    private val calls = mutableListOf<List<String>>()
    private fun gateway(vararg results: CommandResult) = GitHubGateway(Path.of("."), object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                         timeout: Duration, onLine: (String) -> Unit): CommandResult {
            calls.add(arguments)
            return results[calls.lastIndex]
        }
    })
    private val url = "https://github.com/acme/app/actions/runs/123/job/456"

    @Test fun `retries escape rejection and displays plain log text`() {
        val api = gateway(CommandResult(1, "", "the response contains terminal escape sequences; pass --allow-escape-sequences to output it anyway"),
            CommandResult(0, "\u001B[32mReview completed\u001B[0m\n", ""))
        assertEquals("Review completed\n", api.jobLog(url))
        assertEquals("repos/acme/app/actions/jobs/456/logs", calls.first().last())
        assertEquals(calls.first() + "--allow-escape-sequences", calls.last())
    }

    @Test fun `older cli succeeds without new flag and strips hyperlink and color codes`() {
        val api = gateway(CommandResult(0, "\u001B]8;;https://example.com\u001B\\Details\u001B]8;;\u001B\\\n\t\u009B31mError\u009B0m\u0007", ""))
        assertEquals("Details\n\tError", api.jobLog(url))
        assertEquals(1, calls.size)
    }

    @Test fun `unrelated failures are not retried`() {
        val error = assertFailsWith<IllegalStateException> { gateway(CommandResult(1, "", "HTTP 403 forbidden")).jobLog(url) }
        assertTrue(error.message.orEmpty().contains("HTTP 403"))
        assertEquals(1, calls.size)
    }
}
