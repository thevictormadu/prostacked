package dev.prostacked.core

private val publicationMarker = Regex("<!-- prostacked:[A-Za-z0-9-]+ -->")
fun editablePublishedBody(body: String) = body.replace(publicationMarker, "").trimEnd('\n', '\r')
fun canEditPublished(comment: ReviewComment, account: String) = account.isNotBlank() && comment.author == account && comment.viewerCanUpdate != false
fun canDeletePublished(comment: ReviewComment, account: String) = account.isNotBlank() && comment.author == account && comment.viewerCanDelete != false

/** A comment edit is independent of the submitted review's approval/request-changes decision. */
class PublishedCommentEditing(private val api: GitHubGateway, private val store: ReviewStore) {
    fun change(repo: Repository, pr: Int, account: String, before: ReviewComment, body: String?): ReviewComment? {
        require(if (body == null) canDeletePublished(before, account) else canEditPublished(before, account)) { "You cannot modify this published comment." }
        require(body == null || editablePublishedBody(body).isNotBlank()) { "A comment cannot be empty." }
        check(api.account() == account) { "GitHub account changed. Refresh before editing this comment." }
        val latest = api.reviewComment(repo, before.id)
        check(latest.author == account && latest.body == before.body) { "This comment changed on GitHub. Refresh before editing or deleting it." }
        val after = if (body == null) { api.deleteReviewComment(repo, before.id); null } else {
            val markers = publicationMarker.findAll(before.body).map { it.value }.distinct().joinToString("\n")
            val updated = api.updateReviewComment(repo, before.id, editablePublishedBody(body) + if (markers.isBlank()) "" else "\n\n$markers")
            before.copy(body = updated.body)
        }
        store.reconcilePublishedComment(account, repo.slug, pr, before, after)
        return after
    }
}

fun ReviewSnapshot.withPublishedComment(before: ReviewComment, after: ReviewComment?): ReviewSnapshot = copy(
    threads = threads.mapNotNull { thread ->
        val comments = thread.comments.mapNotNull { if (it.id == before.id) after else it }
        thread.copy(comments = comments).takeIf { comments.isNotEmpty() }
    },
)
