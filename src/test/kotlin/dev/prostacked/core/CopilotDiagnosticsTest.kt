package dev.prostacked.core

import org.junit.jupiter.api.Test
import kotlin.test.*

class CopilotDiagnosticsTest {
    @Test fun `final review tolerates introductory prose and escaped Markdown punctuation`() {
        val content = """CRLF is intact, so I found nothing to flag.

            {"summary":"Regenerates gradlew\.bat with {local} scope.","inspectedFiles":["gradlew\.bat"],"findings":[]}
        """.trimIndent()
        val output = com.google.gson.Gson().toJson(objectOf("type" to "assistant.message", "data" to objectOf("content" to content)))
        val result = CopilotRunner.parseResult(output)
        assertEquals("gradlew.bat", result.getAsJsonArray("inspectedFiles")[0].asString)
        assertEquals("Regenerates gradlew.bat with {local} scope.", result.str("summary"))
        assertTrue(result.getAsJsonArray("findings").isEmpty)
    }

    @Test fun `normal JSON escapes remain intact and incomplete or ambiguous results fail`() {
        val result = parseStructuredAssistantResult("""Done. {"summary":"Line\nNext \\path \"quoted\"","findings":[]}""")
        assertEquals("Line\nNext \\path \"quoted\"", result.str("summary"))
        assertFails { parseStructuredAssistantResult("""Done. {"findings":[]""") }
        assertFails { parseStructuredAssistantResult("""{"findings":[]} {"findings":[1]}""") }
        assertFails { parseStructuredAssistantResult("""Done. {"summary":"bad\q"}""") }
    }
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
