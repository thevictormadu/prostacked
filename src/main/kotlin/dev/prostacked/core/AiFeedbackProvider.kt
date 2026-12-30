package dev.prostacked.core

/** UI feedback actions depend on this contract, not a particular CLI/provider. */
interface AiFeedbackProvider {
    fun analyze(snapshot: ReviewSnapshot, thread: ReviewThread, cancel: Cancellation, progress: (String) -> Unit): Assessment
    fun generateReply(snapshot: ReviewSnapshot, thread: ReviewThread, assessment: Assessment,
                      cancel: Cancellation, progress: (String) -> Unit): String
    fun prepareTerminalFix(snapshot: ReviewSnapshot, thread: ReviewThread, cancel: Cancellation): AiTerminalCommand
}

data class AiTerminalCommand(val directory: java.nio.file.Path, val title: String, val arguments: List<String>, val completionFile: java.nio.file.Path? = null)

/** Re-analysis must never overwrite an edited reply or add duplicate pending AI replies. */
fun feedbackReplyDraft(account: String, repo: String, pr: Int, thread: ReviewThread, assessment: Assessment,
                       existing: List<ReviewDraft>): ReviewDraft? {
    if (assessment.suggestedReply.isBlank() || thread.comments.isEmpty()) return null
    if (existing.any { it.account == account && it.repo == repo && it.pr == pr && it.threadId == thread.id &&
            it.kind == DraftKind.REPLY && it.aiGenerated && it.state != DraftState.PUBLISHED }) return null
    return ReviewDraft(account = account, repo = repo, pr = pr, kind = DraftKind.REPLY,
        threadId = thread.id, replyTo = thread.comments.first().id, body = assessment.suggestedReply, aiGenerated = true)
}

/** AI-reported details are displayed as text, never executed or interpreted as markup. */
internal data class TerminalFixSummary(
    val status: String,
    val summary: String = "No summary was provided. Check the terminal for details.",
    val files: List<String> = emptyList(),
    val validation: List<String> = emptyList(),
    val unresolved: List<String> = emptyList(),
    /** The branch the AI says already has the fix, when it made no edits here. */
    val fixedInLayer: String? = null,
)

/** Incomplete writes are ignored until the agent has finished writing its receipt. */
internal fun terminalFixSummary(path: java.nio.file.Path?): TerminalFixSummary? = runCatching {
    if (path == null || !java.nio.file.Files.isRegularFile(path) || java.nio.file.Files.size(path) > 65536) return@runCatching null
    val objectValue = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(path)).asJsonObject
    fun text(name: String): String? = objectValue[name]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
        ?.asString?.trim()?.take(8000)?.takeIf { it.isNotEmpty() }
    fun lines(name: String): List<String> = objectValue[name]?.takeIf { it.isJsonArray }?.asJsonArray
        ?.filter { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.map { it.asString.trim().take(2000) }
        ?.filter { it.isNotEmpty() }?.take(100).orEmpty()
    val status = text("status")?.takeIf { it == "completed" || it == "failed" } ?: return@runCatching null
    TerminalFixSummary(status, text("summary") ?: "No summary was provided. Check the terminal for details.",
        lines("files"), lines("validation"), lines("unresolved"), text("fixedInLayer").takeIf { status == "completed" && lines("files").isEmpty() })
}.getOrNull()

internal fun terminalFixOutcome(path: java.nio.file.Path?): String? = terminalFixSummary(path)?.status
