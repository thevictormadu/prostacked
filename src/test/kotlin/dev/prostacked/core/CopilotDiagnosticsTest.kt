package dev.prostacked.core

import org.junit.jupiter.api.Test
import kotlin.test.*

class CopilotDiagnosticsTest {
    @Test fun `literal tool invocation is rejected rather than treated as a completed review`() {
        val output = com.google.gson.Gson().toJson(objectOf("type" to "assistant.message", "data" to objectOf(
            "content" to "<invoke name=\"grep\"><parameter name=\"pattern\">validateConnectionString</parameter></invoke>")))
        val failure = assertFailsWith<IllegalStateException> { CopilotRunner.parseResult(output) }
        assertContains(failure.message!!, "validateConnectionString")
    }

    @Test fun `unexpected assistant response is available in error details`() {
        val output = """{"type":"assistant.message","data":{"content":"Please authenticate before continuing."}}"""
        val error = assertFailsWith<IllegalStateException> { CopilotRunner.parseResult(output) }
        assertContains(error.message!!, "Please authenticate before continuing.")
        assertContains(error.message!!, "Event types: assistant.message")
    }

    @Test fun `missing final answer reports events without dumping tool payloads`() {
        val error = assertFailsWith<IllegalStateException> {
            CopilotRunner.parseResult("""{"type":"tool.execution_complete","data":{"content":"private tool output"}}""")
        }
        assertContains(error.message!!, "No assistant.message content found")
        assertFalse(error.message!!.contains("private tool output"))
    }

    @Test fun `empty output is explained`() {
        val error = assertFailsWith<IllegalStateException> { CopilotRunner.parseResult("") }
        assertContains(error.message!!, "(empty response)")
    }
}
