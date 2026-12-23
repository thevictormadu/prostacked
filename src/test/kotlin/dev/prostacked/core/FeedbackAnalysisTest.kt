package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class FeedbackAnalysisTest {
    @TempDir lateinit var root: Path
    private val response = """{"verdict":"Recommended fix","explanation":"The published calculation subtracts cents instead of a percentage.","evidence":["b.kt:1"]}"""
    private fun fixture(): ReviewSnapshot {
        val git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "feature"); git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(root.resolve("a.kt"), "PUBLISHED_FIRST\n")
        Files.writeString(root.resolve("b.kt"), "PUBLISHED_SECOND_" + "x".repeat(1800) + "_FULL_END\n")
        Files.createDirectories(root.resolve("tests")); Files.writeString(root.resolve("tests/RelatedTest.kt"), "related code")
        git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "fixture")
        val head = git.head()
        val comment = ReviewComment(10, "comment", "reviewer", "Does this apply a percentage discount?", "", "")
        val thread = ReviewThread("thread", "b.kt", 1, null, DiffSide.RIGHT, false, false, listOf(comment, comment.copy(id = 11, body = "Please check the tests as well.")))
        return ReviewSnapshot(PullRequest(1, "Pricing PR", "Apply percentage discounts", "author", "feature", "main", head, head, "open", false, "", "id", "acme/app"),
            listOf("a.kt", "b.kt").map { ChangedFile(it, null, "modified", 1, 1, "@@ -1 +1 @@\n-old\n+new") }, listOf(thread), emptyList(), emptyList(), head)
    }
    private fun runner(answer: String = response, inspect: (String) -> Unit = {}) = object : ProcessRunner({ mapOf("copilot" to Path.of(System.getProperty("java.home"), "bin", "java").toString()) }) {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
            if (arguments.first() == "copilot") { inspect(input!!); return CommandResult(0, answer, "") }
            return super.run(root, arguments, input, cancellation, timeout, onLine)
        }
    }
    @Test fun `analysis sends review feedback and revision pointers without embedding repository sources`() {
        val snapshot = fixture(); Files.writeString(root.resolve("a.kt"), "LOCAL_ONLY_FIX")
        var calls = 0
        val provider: AiFeedbackProvider = CopilotRunner(root, runner(inspect = { prompt ->
            calls++
            listOf("PUBLISHED_FIRST", "PUBLISHED_SECOND_", "_FULL_END", "LOCAL_ONLY_FIX").forEach { assertFalse(prompt.contains(it)) }
            listOf(snapshot.pr.headSha, snapshot.pr.baseSha, "Please check the tests as well.", "Apply percentage discounts", "git show").forEach { assertContains(prompt, it) }
             assertContains(prompt, "Do not edit files")
            assertContains(prompt, "Check backward compatibility. https://example.com/spec")
        }), root.resolve("receipt.json"), options = CopilotOptions(maxFiles = 1, maxFileCharacters = 1000),
            additionalContext = "Check backward compatibility. https://example.com/spec")
        val assessment = provider.analyze(snapshot, snapshot.threads.single(), Cancellation()) {}
        assertEquals("Recommended fix", assessment.verdict); assertEquals(1, calls)
        assertTrue(assessment.suggestedReply.isEmpty())
        assertEquals("LOCAL_ONLY_FIX", Files.readString(root.resolve("a.kt")))
        assertFalse(Files.exists(root.resolve("receipt.json")))
    }
    @Test fun `reply generation sends only assessment context`() {
        val snapshot = fixture()
        val assessment = Assessment("thread", "Already addressed", "The published fix handles the input.", listOf("b.kt:1"))
        val provider = CopilotRunner(root, runner("""{"reply":"Thanks, this is addressed in the published change."}""") { prompt ->
            assertContains(prompt, assessment.verdict)
            assertContains(prompt, assessment.explanation)
            assertContains(prompt, "b.kt:1")
            assertFalse(prompt.contains(snapshot.pr.headSha))
            assertFalse(prompt.contains(snapshot.pr.body))
            assertFalse(prompt.contains(snapshot.threads.single().comments.first().body))
        }, root.resolve("receipt.json"))
        assertEquals("Thanks, this is addressed in the published change.",
            provider.generateReply(snapshot, snapshot.threads.single(), assessment, Cancellation()) {})
    }

    @Test fun `analysis rejects an unpublished thread and incomplete AI output`() {
        val snapshot = fixture()
        val provider = CopilotRunner(root, runner("{}"), root.resolve("receipt.json"))
        assertFailsWith<IllegalArgumentException> { provider.analyze(snapshot, snapshot.threads.single().copy(id = "local-draft"), Cancellation()) {} }
        assertFailsWith<IllegalArgumentException> { provider.analyze(snapshot, snapshot.threads.single(), Cancellation()) {} }
    }
    @Test fun `checkout edits made during analysis invalidate the result`() {
        val snapshot = fixture()
        val provider = CopilotRunner(root, runner(inspect = { Files.writeString(root.resolve("a.kt"), "User edited during analysis") }), root.resolve("receipt.json"))
        assertFailsWith<IllegalStateException> { provider.analyze(snapshot, snapshot.threads.single(), Cancellation()) {} }
        assertEquals("User edited during analysis", Files.readString(root.resolve("a.kt")))
    }
    @Test fun `fix prepares an interactive CLI with context while preserving dirty and staged work`() {
        val snapshot = fixture()
        Files.writeString(root.resolve("a.kt"), "My existing local edit")
        val git = GitWorkspace(root, ProcessRunner()); git.git("add", "a.kt")
        val staged = git.git("diff", "--cached")
        val attachmentFile = root.resolve("reference image.png"); Files.write(attachmentFile, byteArrayOf(1, 2, 3))
        val provider: AiFeedbackProvider = CopilotRunner(root, runner(), root.resolve(".git/sessions/receipt.json"),
            options = CopilotOptions(model = "chosen-fix-model"), additionalContext = "Keep the public interface intact.",
            attachment = ReviewAttachment(attachmentFile, "Reference", null))
        val command = provider.prepareTerminalFix(snapshot, snapshot.threads.single(), Cancellation())
        assertEquals(root, command.directory)
        assertContains(command.arguments, "--interactive")
        assertEquals("chosen-fix-model", command.arguments[command.arguments.indexOf("--model") + 1])
        assertFalse(command.arguments.contains("--attachment"))
        assertContains(command.arguments, "shell(git push)"); assertContains(command.arguments, "shell(git commit)")
        assertContains(command.arguments, "write"); assertFalse(command.arguments.contains("--no-ask-user"))
        val prompt = command.arguments[command.arguments.indexOf("--interactive") + 1]
        assertNotNull(command.completionFile)
        assertFalse(Files.exists(command.completionFile))
        assertContains(prompt, command.completionFile.toString())
        assertContains(prompt, "final tool action")
        assertContains(prompt, "directly in this repository"); assertContains(prompt, "Preserve existing staged")
        val context = Files.walk(root.resolve(".git/sessions/terminal-context")).use { paths -> paths.filter { it.fileName.toString() == "review-context.json" }.findFirst().get() }
        val text = Files.readString(context)
        assertEquals("Keep the public interface intact.", com.google.gson.JsonParser.parseString(text).obj().str("fixInstructions"))
        assertFalse(command.arguments.any { "Keep the public interface intact." in it })
        assertContains(text, "b.kt"); assertContains(text, "Please check the tests as well."); assertEquals(1, com.google.gson.JsonParser.parseString(text).asJsonObject["publishedThread"].asJsonObject["line"].asInt)
        val reference = Path.of(com.google.gson.JsonParser.parseString(text).asJsonObject["attachedReference"].asJsonObject["path"].asString)
        assertContentEquals(Files.readAllBytes(attachmentFile), Files.readAllBytes(reference))
        assertContains(prompt, "@${reference.toAbsolutePath()}")
        assertEquals("My existing local edit", Files.readString(root.resolve("a.kt")))
        assertEquals(staged, git.git("diff", "--cached")); assertEquals(snapshot.localHead, git.head())
    }
    @Test fun `Claude fix sessions accept edits but block publishing commands and pass the prompt after the options`() {
        val snapshot = fixture()
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val command = CopilotRunner(root, ProcessRunner { mapOf("claude" to java) }, root.resolve(".git/sessions/receipt.json"),
            options = CopilotOptions(model = "opus"), provider = AiProvider.CLAUDE)
            .prepareTerminalFix(snapshot, snapshot.threads.single(), Cancellation())
        val arguments = command.arguments
        assertEquals("acceptEdits", arguments[arguments.indexOf("--permission-mode") + 1])
        assertContains(arguments, "--safe-mode")
        listOf("Bash(git push *)", "Bash(git commit *)", "Bash(gh *)", "Edit(.git/**)").forEach { assertContains(arguments, it) }
        assertEquals("opus", arguments[arguments.indexOf("--model") + 1])
        assertEquals("--", arguments[arguments.size - 2])
        assertContains(arguments.last(), command.completionFile.toString())
    }
    @Test fun `Gemini fix sessions accept edits and load a policy that denies publishing commands`() {
        val snapshot = fixture()
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val command = CopilotRunner(root, ProcessRunner { mapOf("gemini" to java) }, root.resolve(".git/sessions/receipt.json"),
            options = CopilotOptions(model = "pro"), provider = AiProvider.GEMINI)
            .prepareTerminalFix(snapshot, snapshot.threads.single(), Cancellation())
        val arguments = command.arguments
        assertEquals("auto_edit", arguments[arguments.indexOf("--approval-mode") + 1])
        assertEquals("none", arguments[arguments.indexOf("--extensions") + 1])
        assertEquals("pro", arguments[arguments.indexOf("--model") + 1])
        val policy = kotlin.io.path.Path(arguments[arguments.indexOf("--policy") + 1]).toFile().readText()
        listOf("\"git push\"", "\"git commit\"", "\"gh\"", "decision = \"deny\"", "\"write_file\", \"replace\"").forEach { assertContains(policy, it) }
        assertEquals("--prompt-interactive", arguments[arguments.size - 2])
        assertContains(arguments.last(), command.completionFile.toString())
    }
    @Test fun `reply drafts stay private and reanalysis preserves edited drafts without duplication`() {
        val snapshot = fixture(); val thread = snapshot.threads.single()
        val assessment = Assessment(thread.id, "Recommended fix", "Reason", listOf("b.kt:1"), "Suggested response")
        val draft = feedbackReplyDraft("me", "acme/app", 1, thread, assessment, emptyList())!!
        assertTrue(draft.aiGenerated); assertEquals(DraftState.DRAFT, draft.state); assertEquals(10L, draft.replyTo)
        assertEquals(DraftKind.REPLY, draft.kind)
        val edited = draft.edit("My own changes to this reply")
        assertNull(feedbackReplyDraft("me", "acme/app", 1, thread, assessment, listOf(edited)))
        assertEquals("My own changes to this reply", edited.body)
    }
    @Test fun `GitHub pending review comments are excluded and resolution permissions are retained`() {
        val api = object : GitHubGateway(root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: com.google.gson.JsonObject?): com.google.gson.JsonElement {
                if (endpoint == "graphql") return com.google.gson.JsonParser.parseString("""{"data":{"repository":{"pullRequest":{"reviewThreads":{"nodes":[{"id":"thread","path":"a.kt","line":1,"diffSide":"RIGHT","isResolved":false,"isOutdated":false,"viewerCanResolve":true,"viewerCanUnresolve":false,"comments":{"nodes":[{"databaseId":1,"id":"published","author":{"login":"reviewer"},"body":"Published","pullRequestReview":{"state":"COMMENTED"}},{"databaseId":2,"id":"pending","author":{"login":"me"},"body":"Not published","pullRequestReview":{"state":"PENDING"}}],"pageInfo":{"hasNextPage":false}}}],"pageInfo":{"hasNextPage":false}}}}}}""")
                return com.google.gson.JsonArray()
            }
        }
        val thread = api.threads(Repository(root, "acme", "app"), 1).single()
        assertEquals(listOf(1L), thread.comments.map { it.id }); assertEquals(true, thread.viewerCanResolve); assertEquals(false, thread.viewerCanUnresolve)
    }
}
