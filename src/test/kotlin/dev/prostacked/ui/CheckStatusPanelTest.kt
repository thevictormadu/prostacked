package dev.prostacked.ui

import dev.prostacked.core.CheckResult
import org.junit.jupiter.api.Test
import kotlin.test.*

class CheckStatusPanelTest {
    @Test fun `failed checks come first and retain their individual destinations`() {
        val passed = CheckResult("build", "completed", "success", "https://github.com/acme/app/actions/runs/1")
        val failed = CheckResult("tests", "completed", "failure", "https://github.com/acme/app/actions/runs/2")
        val pending = CheckResult("deploy", "queued", "", "https://ci.example.com/deploy")
        val legacyError = CheckResult("external", "error", "error", "https://ci.example.com/error")
        val checks = listOf(passed, pending, failed, legacyError)
        assertEquals("2 failing checks", checkStatusText(checks))
        assertEquals(listOf(failed, legacyError, pending, passed), checkDetailsOrder(checks))
        assertEquals(failed.url, checkDetailsOrder(checks).first().url)
    }

    @Test fun `pending and skipped checks are not described as passing`() {
        assertEquals("No checks reported", checkStatusText(emptyList()))
        assertEquals("1 check pending", checkStatusText(listOf(CheckResult("build", "in_progress", "", ""))))
        assertEquals("Checks completed", checkStatusText(listOf(CheckResult("build", "completed", "skipped", ""))))
        assertEquals("All reported checks passed", checkStatusText(listOf(CheckResult("build", "success", "success", ""))))
        for (conclusion in listOf("timed_out", "startup_failure", "stale", "cancelled", "action_required")) {
            assertEquals("1 failing check", checkStatusText(listOf(CheckResult("build", "completed", conclusion, ""))))
        }
    }
}
