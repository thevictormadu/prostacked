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

/** A session-specific receipt, written only after the interactive agent finishes its fix. */
internal fun terminalFixOutcome(path: java.nio.file.Path?): String? = runCatching {
    if (path == null || !java.nio.file.Files.isRegularFile(path) || java.nio.file.Files.size(path) > 4096) return@runCatching null
    com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(path)).asJsonObject["status"]?.asString
        ?.takeIf { it == "completed" || it == "failed" }
}.getOrNull()
