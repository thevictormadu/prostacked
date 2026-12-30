package dev.prostacked.core

import java.nio.file.Path
import java.util.UUID

data class Repository(val root: Path, val owner: String, val name: String, val remote: String = "origin") {
    val slug get() = "$owner/$name"
}
data class PullRequest(
    val number: Int, val title: String, val body: String, val author: String,
    val head: String, val base: String, val headSha: String, val baseSha: String,
    val state: String, val draft: Boolean, val url: String, val nodeId: String,
    val headRepository: String, val mergeable: String = "unknown",
    val reviewDecision: String = "", val checksStatus: String = "", val requestedReviewers: List<String> = emptyList(),
    val createdAt: String? = null, val updatedAt: String? = null, val commentCount: Int? = null,
    val labels: List<String>? = emptyList(), val assignees: List<String>? = emptyList(), val avatarUrl: String? = null,
    val onlyOptionalCheckIssues: Boolean = false,
) {
    override fun toString() = "#$number  $title  ·  $head${if (draft) " · Draft" else ""}"
}
data class ChangedFile(val path: String, val previousPath: String?, val status: String,
                       val additions: Int, val deletions: Int, val patch: String?, val viewed: Boolean? = null) {
    override fun toString() = "$path  +$additions −$deletions"
}
data class ReviewComment(val id: Long, val nodeId: String, val author: String, val body: String,
                         val url: String, val createdAt: String,
                         val isCopilotReview: Boolean = false, val copilotSeverity: CopilotSeverity? = null,
                         val viewerCanUpdate: Boolean? = null, val viewerCanDelete: Boolean? = null, val avatarUrl: String? = null)
enum class CopilotSeverity(val label: String) {
    HIGH("High"), MEDIUM("Medium"), LOW("Low");
    companion object {
        fun fromGitHub(value: String): CopilotSeverity? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}
data class ReviewThread(val id: String, val path: String, val line: Int?, val startLine: Int?,
                        val side: DiffSide, val resolved: Boolean, val outdated: Boolean,
                        val comments: List<ReviewComment>, val viewerCanResolve: Boolean? = null, val viewerCanUnresolve: Boolean? = null)
enum class DiffSide { LEFT, RIGHT }
data class LineAnchor(val commit: String, val path: String, val side: DiffSide,
                      val startLine: Int, val endLine: Int) {
    init { require(startLine > 0 && endLine >= startLine) { "Select a valid contiguous line range." } }
}
enum class DraftKind { INLINE, REPLY, GENERAL, REVIEW }
enum class DraftState { DRAFT, READY, PUBLISHING, PUBLISHED, FAILED, NEEDS_RECHECK }
data class ReviewDraft(
    val id: String = UUID.randomUUID().toString(), val account: String, val repo: String,
    val pr: Int, val kind: DraftKind, val anchor: LineAnchor? = null,
    val threadId: String? = null, val replyTo: Long? = null,
    val body: String, val aiGenerated: Boolean = false, val state: DraftState = DraftState.DRAFT,
    val remoteId: String? = null, val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(), val reviewEvent: String = "COMMENT",
    /** A follow-up AI review found this unpublished finding fixed. */
    val addressed: Boolean = false,
) {
    fun edit(text: String) = copy(body = text, state = if (state == DraftState.NEEDS_RECHECK) state else DraftState.DRAFT, error = if (state == DraftState.NEEDS_RECHECK) error else null)
    fun ready(): ReviewDraft {
        require(body.isNotBlank()) { "A comment cannot be empty." }
        require(state !in setOf(DraftState.PUBLISHED, DraftState.PUBLISHING, DraftState.NEEDS_RECHECK)) {
            "Recheck this comment's location before marking it ready."
        }
        return copy(state = DraftState.READY, error = null)
    }
    val marker get() = "<!-- prostacked:$id -->"
    val publishedBody get() = "$body\n\n$marker"
}
data class StackLayer(val branch: String, val pr: Int?, val state: String = "local", val title: String = "")
data class PrStack(val number: Int?, val base: String, val layers: List<StackLayer>, val locallyModified: Boolean = false) {
    override fun toString() = "${number?.let { "Stack #$it" } ?: "Local stack"} · ${layers.firstOrNull()?.branch.orEmpty()} → ${layers.lastOrNull()?.branch.orEmpty()}"
}
data class CheckResult(val name: String, val status: String, val conclusion: String,
                       val url: String, val summary: String = "") {
    override fun toString() = "$name · ${conclusion.ifBlank { status }}"
}
data class Assessment(val threadId: String, val verdict: String, val explanation: String,
                      val evidence: List<String>, val suggestedReply: String = "",
                      /** Set when another layer of the stack has the fix, or should. */
                      val layer: StackFinding? = null, val uncheckedLayers: List<String> = emptyList())
data class ReviewSnapshot(val pr: PullRequest, val files: List<ChangedFile>,
                          val threads: List<ReviewThread>, val conversation: List<ReviewComment>,
                          val checks: List<CheckResult>, val localHead: String,
                          val activity: List<PullRequestActivity>? = null, val activityError: String? = null,
                          val publishedBaseSha: String? = null,
                          val reviewerStatuses: List<ReviewerStatus>? = null)
data class ReviewerStatus(val author: String, val state: String, val avatarUrl: String? = null)
data class PullRequestActivity(val id: String, val kind: String, val author: String, val createdAt: String,
                               val title: String, val body: String = "", val url: String = "",
                               val reviewState: String? = null, val avatarUrl: String? = null)
