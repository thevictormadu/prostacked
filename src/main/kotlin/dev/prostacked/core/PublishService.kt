package dev.prostacked.core

/** Every write has a durable marker. An ambiguous response is reconciled before another POST. */
class PublishService(private val github: GitHubGateway, private val store: ReviewStore) {
    fun publish(repo: Repository, pr: PullRequest, account: String, selected: Set<String>,
                expected: Collection<ReviewDraft>? = null): List<ReviewDraft> {
        val current = github.pull(repo, pr.number)
        check(current.headSha == pr.headSha) { "The PR changed. Refresh and recheck drafts before publishing." }
        val reviews = github.reviews(repo, pr.number)
        check(reviews.none { it.str("state") == "PENDING" && it.child("user").str("login") == account }) {
            "You have a pending GitHub review. Submit or discard it in the client where you started it, then retry."
        }
        val inline = github.reviewComments(repo, pr.number)
        val general = github.conversation(repo, pr.number)
        val candidates = store.list(account, repo.slug, pr.number).filter { it.id in selected && it.state != DraftState.PUBLISHED }
        if (expected != null) {
            val preview = expected.associateBy { it.id }
            check(preview.keys == selected && candidates.map { it.id }.toSet() == selected && candidates.all { it == preview[it.id] }) {
                "A selected draft changed. Reopen Submit review to check the current text."
            }
        }
        check(candidates.count { it.kind == DraftKind.REVIEW } <= 1) { "Publish one review summary at a time." }
        val remaining = mutableListOf<ReviewDraft>()
        candidates.forEach { d ->
            val receipt = when (d.kind) {
                DraftKind.REVIEW -> reviews.firstOrNull { d.marker in it.str("body") }?.long("id")?.toString()
                DraftKind.GENERAL -> general.firstOrNull { d.marker in it.body }?.id?.toString()
                else -> inline.firstOrNull { d.marker in it.body }?.id?.toString()
            }
            if (receipt != null) store.save(d.copy(state = DraftState.PUBLISHED, remoteId = receipt, error = null))
            else {
                check(d.state in setOf(DraftState.READY, DraftState.FAILED, DraftState.PUBLISHING)) { "Only ready comments may be published." }
                check(d.anchor == null || d.anchor.commit == current.headSha) { "A selected comment needs its location rechecked." }
                remaining.add(d)
            }
        }
        fun send(group: List<ReviewDraft>, action: () -> String) {
            if (group.isEmpty()) return
            group.forEach { store.save(it.copy(state = DraftState.PUBLISHING, error = null)) }
            try {
                val receipt = action()
                group.forEach { store.save(it.copy(state = DraftState.PUBLISHED, remoteId = receipt, error = null)) }
            } catch (e: Exception) {
                group.forEach { store.save(it.copy(state = DraftState.FAILED, error = "${e.message}\nRefresh/reconcile before retrying; GitHub may have accepted this item.")) }
                throw e
            }
        }
        val replies = remaining.filter { it.kind == DraftKind.REPLY }
        if (replies.isNotEmpty() && expected != null) {
            val threads = github.threads(repo, pr.number)
            check(replies.all { d -> threads.any { it.id == d.threadId && it.comments.any { comment -> comment.id == d.replyTo } } }) {
                "A selected reply lost its conversation. Refresh and review those drafts."
            }
        }
        // Replies and general discussion comments have independent API receipts.
        remaining.filter { it.kind == DraftKind.REPLY || it.kind == DraftKind.GENERAL }.forEach { d -> send(listOf(d)) { github.postComment(repo, d) } }
        val review = remaining.filter { it.kind == DraftKind.INLINE || it.kind == DraftKind.REVIEW }
        check(review.count { it.kind == DraftKind.REVIEW } <= 1) { "Publish one review summary at a time." }
        send(review) { github.postReview(repo, current, review) }
        return store.list(account, repo.slug, pr.number)
    }
}
