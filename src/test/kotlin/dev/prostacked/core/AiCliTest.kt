package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class AiCliTest {
    @Test fun `stream progress uses readable phases and ignores unknown transport events`() {
        assertEquals("Thinking…", aiProgressDescription(objectOf("type" to "turn.started")))
        assertEquals("Inspecting context…", aiProgressDescription(com.google.gson.JsonParser.parseString(
            """{"type":"item.started","item":{"type":"command_execution"}}""").asJsonObject))
        assertNull(aiProgressDescription(objectOf("type" to "future.internal.event")))
    }
    @Test fun `oversized UTF8 requests are rejected before starting a provider`() {
        assertTrue(aiPromptFitsBudget("a".repeat(120_000)))
        assertFalse(aiPromptFitsBudget("界".repeat(40_001)))
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult =
                error("Provider should not start")
        }
        val failure = assertFailsWith<IllegalArgumentException> {
            AiCli(AiProvider.COPILOT, runner, Path.of("/tmp"), CopilotOptions(), null)
                .call("a".repeat(120_001), Cancellation()) {}
        }
        assertContains(failure.message.orEmpty(), "Nothing was sent")
    }
    @TempDir lateinit var root: Path
    @Test fun `context exhaustion retries once with targeted repository inspection`() {
        var calls = 0
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                calls++
                if (calls == 1) return CommandResult(1, "", "Request exceeds the model's prompt budget after reserving output")
                assertFalse(arguments.contains("--excluded-tools"))
                assertContains(input!!, "CONTEXT RECOVERY")
                return CommandResult(0, "{\"findings\":[]}", "")
            }
        }
        val cli = AiCli(AiProvider.COPILOT, runner, root, CopilotOptions(), null)
        cli.call("Review supplied evidence", Cancellation()) {}
        assertEquals(2, calls); assertTrue(cli.usedContextRecovery)
    }
    @Test fun `context retry does not loop indefinitely`() {
        var calls = 0
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                calls++; return CommandResult(1, "", "Request exceeds the model's prompt budget after reserving output")
            }
        }
        assertFails { AiCli(AiProvider.COPILOT, runner, root, CopilotOptions(), null).call("review", Cancellation()) {} }
        assertEquals(2, calls)
    }

    @Test fun `nested provider error messages are readable rather than raw JSON`() {
        val detail = "The model requires a newer version of Codex. Please upgrade."
        assertEquals(detail, readableAiError(json.toJson(objectOf("error" to objectOf("message" to detail)))))
    }
    @Test fun `both providers use their own CLI model and read-only review commands`() {
        for (provider in listOf(AiProvider.COPILOT, AiProvider.CODEX)) {
            val images = listOf("first.png", "second.jpg").map { ReviewAttachment(root.resolve(it), it, null) }
            var called = false
            val runner = object : ProcessRunner() {
                override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                    called = true
                    assertEquals(provider.executable, arguments.first())
                    val flag = if (provider == AiProvider.CODEX) "--image" else "--attachment"
                    assertEquals(images.map { it.path.toString() }, arguments.windowed(2).filter { it.first() == flag }.map { it.last() })
                    assertEquals("selected-model", arguments[arguments.indexOf("--model") + 1])
                    assertEquals("Review these changes", input)
                    assertEquals(Duration.ofMinutes(4), timeout)
                    if (provider == AiProvider.CODEX) {
                        assertContains(arguments, "exec"); assertContains(arguments, "read-only")
                        assertContains(arguments, "never"); assertContains(arguments, "project_doc_max_bytes=0")
                    } else {
                        assertContains(arguments, "--no-custom-instructions")
                        assertEquals("view,grep,glob,bash", arguments[arguments.indexOf("--available-tools") + 1])
                        assertEquals("read", arguments[arguments.indexOf("--allow-tool") + 1])
                        assertFalse(arguments.contains("--allow-all-tools"))
                    }
                    return CommandResult(0, if (provider == AiProvider.CODEX)
                        """{"type":"item.completed","item":{"type":"agent_message","text":"{\"findings\":[]}"}}"""
                        else """{"type":"assistant.message","data":{"content":"{\"findings\":[]}"}}""", "")
                }
            }
            val result = AiCli(provider, runner, root, CopilotOptions(model = "selected-model", timeoutMinutes = 4), images)
                .call("Review these changes", Cancellation()) {}
            assertTrue(called); assertTrue(result.getAsJsonArray("findings").isEmpty)
        }
    }
    @Test fun `assessment replies honor the configured model for both providers`() {
        for (provider in AiProvider.entries) {
            for (model in listOf("  selected-model  ", "")) {
                var called = false
                val runner = object : ProcessRunner() {
                    override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                                     timeout: Duration, onLine: (String) -> Unit): CommandResult {
                        called = true
                        assertEquals(provider.executable, arguments.first())
                        if (model.isBlank()) assertFalse("--model" in arguments)
                        else {
                            assertEquals(1, arguments.count { it == "--model" })
                            assertEquals(model.trim(), arguments[arguments.indexOf("--model") + 1])
                        }
                        assertEquals("Assessment only", input)
                        return CommandResult(0, """{"reply":"Thanks for checking."}""", "")
                    }
                }
                val result = AiCli(provider, runner, root, CopilotOptions(model = model), null)
                    .call("Assessment only", Cancellation(), {}, assessmentOnly = true)
                assertTrue(called)
                assertEquals("Thanks for checking.", result.get("reply").asString)
            }
        }
    }

    @Test fun `provider error events are reported even with a zero exit code`() {
        for (provider in AiProvider.entries) {
            val message = assertFailsWith<IllegalStateException> {
                parseAiResult("""{"type":"turn.failed","error":{"message":"Model example is not available for this account"}}""", provider)
            }.message.orEmpty()
            assertContains(message, provider.label); assertContains(message, "Model example is not available")
        }
        assertFails { parseAiResult("{\"type\":\"turn.completed\"}", AiProvider.CODEX).getAsJsonArray("findings").size() }
    }
    @Test fun `failed CLI preserves provider authentication or model error`() {
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit) =
                CommandResult(1, "", "Authentication failed: please run codex login")
        }
        assertContains(assertFails { AiCli(AiProvider.CODEX, runner, root, CopilotOptions(), null).call("review", Cancellation()) {} }.message.orEmpty(), "please run codex login")
    }

    @Test fun `Claude reviews run in print mode with read-only tools and read the final result event`() {
        val image = ReviewAttachment(root.resolve("refs/screen.png"), "screen.png", null)
        var sent = emptyList<String>(); var prompt = ""
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                sent = arguments; prompt = input.orEmpty()
                return CommandResult(0, listOf(
                    """{"type":"system","subtype":"init"}""",
                    """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Read"}]}}""",
                    """{"type":"result","subtype":"success","is_error":false,"result":"Here is the review:\n```json\n{\"findings\":[]}\n```"}"""
                ).joinToString("\n"), "")
            }
        }
        val result = AiCli(AiProvider.CLAUDE, runner, root, CopilotOptions(model = "sonnet"), listOf(image))
            .call("Review these changes", Cancellation()) {}
        assertTrue(result.getAsJsonArray("findings").isEmpty)
        val arguments = sent
        assertEquals(listOf("claude", "-p"), arguments.take(2))
        assertEquals("stream-json", arguments[arguments.indexOf("--output-format") + 1])
        assertEquals("dontAsk", arguments[arguments.indexOf("--permission-mode") + 1])
        assertContains(arguments, "--safe-mode"); assertContains(arguments, "--strict-mcp-config")
        assertEquals("Read,Grep,Glob,Bash", arguments[arguments.indexOf("--tools") + 1])
        assertContains(arguments, "Bash(git diff *)"); assertFalse(arguments.any { it.startsWith("Bash(git push") || it == "Bash" })
        assertEquals(root.resolve("refs").toString(), arguments[arguments.indexOf("--add-dir") + 1])
        assertEquals("sonnet", arguments[arguments.indexOf("--model") + 1])
        assertContains(prompt, "Attached file: ${image.path}")
    }
    @Test fun `Claude assessments get no tools and Claude errors are readable`() {
        assertEquals("", claudePrintArguments(emptyList(), emptyList()).let { it[it.indexOf("--tools") + 1] })
        assertFalse("--allowed-tools" in claudePrintArguments(emptyList(), emptyList()))
        val message = assertFailsWith<IllegalStateException> {
            parseAiResult("""{"type":"result","subtype":"error_during_execution","is_error":true,"errors":["Invalid API key"]}""", AiProvider.CLAUDE)
        }.message.orEmpty()
        assertContains(message, "Claude Code"); assertContains(message, "Invalid API key")
        assertEquals("Inspecting context…", aiProgressDescription(com.google.gson.JsonParser.parseString(
            """{"type":"assistant","message":{"content":[{"type":"tool_use"}]}}""").asJsonObject))
    }
    @Test fun `Gemini reviews run read-only in plan mode and join the streamed answer after the last tool call`() {
        val image = ReviewAttachment(root.resolve("refs/screen.png"), "screen.png", null)
        var sent = emptyList<String>(); var prompt = ""
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                sent = arguments; prompt = input.orEmpty()
                return CommandResult(0, listOf(
                    """{"type":"init","session_id":"s","model":"pro"}""",
                    """{"type":"message","role":"user","content":"Review"}""",
                    """{"type":"message","role":"assistant","content":"Let me look.","delta":true}""",
                    """{"type":"tool_use","tool_name":"read_file","tool_id":"1"}""",
                    """{"type":"tool_result","tool_id":"1","status":"success"}""",
                    """{"type":"error","severity":"warning","message":"Loop detection is approaching its limit"}""",
                    """{"type":"message","role":"assistant","content":"```json\n{\"findings\":","delta":true}""",
                    """{"type":"message","role":"assistant","content":"[]}\n```","delta":true}""",
                    """{"type":"result","status":"success","stats":{}}"""
                ).joinToString("\n"), "")
            }
        }
        val result = AiCli(AiProvider.GEMINI, runner, root, CopilotOptions(model = "pro"), listOf(image))
            .call("Review these changes", Cancellation()) {}
        assertTrue(result.getAsJsonArray("findings").isEmpty)
        assertEquals("gemini", sent.first())
        assertEquals("plan", sent[sent.indexOf("--approval-mode") + 1])
        assertEquals("stream-json", sent[sent.indexOf("--output-format") + 1])
        assertEquals("", sent[sent.indexOf("--prompt") + 1])
        assertEquals(root.resolve("refs").toString(), sent[sent.indexOf("--include-directories") + 1])
        assertEquals("pro", sent[sent.indexOf("--model") + 1])
        assertFalse("--yolo" in sent)
        assertContains(prompt, "Attached file: ${image.path}")
    }
    @Test fun `Gemini error results are readable`() {
        val message = assertFailsWith<IllegalStateException> {
            parseAiResult("""{"type":"result","status":"error","error":{"type":"Error","message":"[API Error: API key not valid.]"}}""", AiProvider.GEMINI)
        }.message.orEmpty()
        assertContains(message, "Gemini CLI"); assertContains(message, "API key not valid")
        assertEquals("Inspecting context…", aiProgressDescription(com.google.gson.JsonParser.parseString("""{"type":"tool_use"}""").asJsonObject))
    }
}
