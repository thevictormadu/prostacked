package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.*

class PublishedCommentEditingTest {
    @TempDir lateinit var root: Path
    private val draft = ReviewDraft(id = "saved-comment", account = "me", repo = "acme/app", pr = 1,
        kind = DraftKind.INLINE, body = "Original", state = DraftState.PUBLISHED,
        anchor = LineAnchor("head", "a.kt", DiffSide.RIGHT, 1, 1), aiGenerated = true)
    private val comment get() = ReviewComment(42, "node", "me", draft.publishedBody, "", "", viewerCanUpdate = true, viewerCanDelete = true)
    private inner class Api : GitHubGateway(root, ProcessRunner()) {
        var body = comment.body
        var fail = false
        val writes = mutableListOf<String>()
        override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
            if (endpoint == "user") return objectOf("login" to "me")
            assertEquals("repos/acme/app/pulls/comments/42", endpoint)
            if (method != "GET") {
                if (fail) error("GitHub permission denied")
                writes.add(method)
                if (method == "PATCH") this.body = body!!.str("body")
            }
            return objectOf("id" to 42, "node_id" to "node", "user" to objectOf("login" to "me"), "body" to this.body)
        }
    }
    @Test fun `edit updates GitHub and published receipt while retaining hidden identity`() {
        val api = Api(); val store = ReviewStore(root.resolve("drafts")); store.save(draft)
        val after = PublishedCommentEditing(api, store).change(Repository(root, "acme", "app"), 1, "me", comment, "Updated\n```suggestion\nnew code\n```")!!
        assertEquals(listOf("PATCH"), api.writes)
        assertContains(after.body, draft.marker)
        assertEquals("Updated\n```suggestion\nnew code\n```", editablePublishedBody(after.body))
        val saved = store.list("me", "acme/app", 1).single()
        assertEquals(DraftState.PUBLISHED, saved.state); assertEquals(draft.id, saved.id)
        assertEquals(editablePublishedBody(after.body), saved.body)
    }
    @Test fun `deletion removes only its published receipt and snapshot comment`() {
        val api = Api(); val store = ReviewStore(root.resolve("drafts")); store.save(draft)
        val pending = draft.copy(id = "pending", state = DraftState.DRAFT); store.save(pending)
        val reply = draft.copy(id = "reply", kind = DraftKind.REPLY, state = DraftState.READY, replyTo = comment.id); store.save(reply)
        assertNull(PublishedCommentEditing(api, store).change(Repository(root, "acme", "app"), 1, "me", comment, null))
        assertEquals(listOf("DELETE"), api.writes)
        val saved = store.list("me", "acme/app", 1)
        assertEquals(pending, saved.first { it.id == pending.id })
        assertEquals(DraftState.NEEDS_RECHECK, saved.first { it.id == reply.id }.state)
        assertFalse(saved.any { it.id == draft.id })
        val other = comment.copy(id = 43, author = "reviewer")
        val pr = PullRequest(1, "PR", "", "me", "feature", "main", "head", "base", "open", false, "", "", "acme/app", reviewDecision = "APPROVED")
        val snapshot = ReviewSnapshot(pr, emptyList(), listOf(ReviewThread("thread", "a.kt", 1, null, DiffSide.RIGHT, false, false, listOf(comment, other))), emptyList(), emptyList(), "head")
        val updated = snapshot.withPublishedComment(comment, null)
        assertEquals(listOf(other), updated.threads.single().comments); assertEquals("APPROVED", updated.pr.reviewDecision)
        assertTrue(updated.withPublishedComment(other, null).threads.isEmpty())
    }
    @Test fun `failed writes retain published state and stale edits do not overwrite GitHub`() {
        val api = Api(); val store = ReviewStore(root.resolve("drafts")); store.save(draft)
        val service = PublishedCommentEditing(api, store); val repo = Repository(root, "acme", "app")
        api.fail = true
        assertFailsWith<IllegalStateException> { service.change(repo, 1, "me", comment, "Updated") }
        assertEquals(listOf(draft), store.list("me", "acme/app", 1))
        api.fail = false; api.body = "Changed elsewhere"
        assertFailsWith<IllegalStateException> { service.change(repo, 1, "me", comment, null) }
        assertTrue(api.writes.isEmpty())
    }
    @Test fun `editing preserves Markdown indentation while hiding publication metadata`() {
        assertEquals("    indented code", editablePublishedBody("    indented code\n\n${draft.marker}"))
    }
    @Test fun `other authors denied permissions and blank edits never write`() {
        val api = Api(); val service = PublishedCommentEditing(api, ReviewStore(root.resolve("drafts"))); val repo = Repository(root, "acme", "app")
        assertFailsWith<IllegalArgumentException> { service.change(repo, 1, "other", comment, "Text") }
        assertFailsWith<IllegalArgumentException> { service.change(repo, 1, "me", comment.copy(viewerCanDelete = false), null) }
        assertFailsWith<IllegalArgumentException> { service.change(repo, 1, "me", comment.copy(viewerCanUpdate = false), "Text") }
        assertFailsWith<IllegalArgumentException> { service.change(repo, 1, "me", comment, "   ") }
        assertTrue(api.writes.isEmpty())
    }
}
