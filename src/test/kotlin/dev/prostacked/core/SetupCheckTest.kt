package dev.prostacked.core

import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class SetupCheckTest {
    private val root = Path.of(".")
    private fun gh(auth: CommandResult, repo: CommandResult = CommandResult(0, "https://github.com/acme/app\n", "")) =
        object : ProcessRunner({ mapOf("gh" to "/bin/sh") }) {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit) =
                if (arguments[1] == "auth") auth else repo
        }

    @Test fun `first connection failures explain the missing prerequisite`() {
        assertEquals(SetupIssue.GH_MISSING, diagnoseSetup(root, ProcessRunner { mapOf("gh" to "/missing/gh") }))
        val signedOut = CommandResult(1, "", "You are not logged into any GitHub hosts. To log in, run: gh auth login")
        assertEquals(SetupIssue.SIGNED_OUT, diagnoseSetup(root, gh(signedOut)))
        val ok = CommandResult(0, "", "")
        assertEquals(SetupIssue.NOT_GITHUB, diagnoseSetup(root, gh(ok, CommandResult(0, "https://gitlab.com/acme/app", ""))))
        assertEquals(SetupIssue.NOT_GITHUB, diagnoseSetup(root, gh(ok, CommandResult(1, "", "no git remotes found"))))
        assertNull(diagnoseSetup(root, gh(ok)))
        assertNull(diagnoseSetup(root, gh(CommandResult(1, "", "network unreachable"))))
    }
}
