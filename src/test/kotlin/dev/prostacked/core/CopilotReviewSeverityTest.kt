package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class CopilotReviewSeverityTest {
    private val repo = Repository(Path.of("."), "acme", "app")
    private fun row(id: Int, copilot: Boolean?, severity: String?) = objectOf("id" to id,
        "user" to objectOf("login" to "copilot-pull-request-reviewer[bot]"), "body" to "High priority finding",
        "is_copilot_code_review" to copilot, "copilot_code_review_severity" to severity)

    @Test fun `only GitHub supplied Copilot severities are imported`() {
        val rows = listOf(row(1, true, "high"), row(2, true, "medium"), row(3, true, "low"),
            row(4, true, null), row(5, true, "unknown"), row(6, false, "high"), row(7, null, "high"))
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?) = json.toJsonTree(rows)
        }
        val comments = api.reviewComments(repo, 7)
        assertEquals(listOf(CopilotSeverity.HIGH, CopilotSeverity.MEDIUM, CopilotSeverity.LOW, null, null, null, null), comments.map { it.copilotSeverity })
        assertTrue(comments[3].isCopilotReview)
        assertFalse(comments[6].isCopilotReview, "A bot name or comment text is not proof of Copilot provenance")
    }

    private fun threadResponse(): JsonObject = objectOf("data" to objectOf("repository" to objectOf("pullRequest" to
        objectOf("reviewThreads" to objectOf("nodes" to listOf(objectOf("id" to "thread", "path" to "Auth.cs", "line" to 8,
            "diffSide" to "RIGHT", "comments" to objectOf("nodes" to listOf(objectOf("databaseId" to 101, "id" to "comment101",
                "author" to objectOf("login" to "copilot-pull-request-reviewer[bot]"), "body" to "Keep this thread body")),
                "pageInfo" to objectOf("hasNextPage" to false)))), "pageInfo" to objectOf("hasNextPage" to false))))))

    @Test fun `paginated REST metadata joins GraphQL comments by ID without changing anchors or content`() {
        val requested = mutableListOf<String>()
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                requested.add(endpoint)
                if (endpoint == "graphql") return threadResponse()
                assertEquals("GET", method)
                return json.toJsonTree(if (endpoint.endsWith("page=1")) (1..100).map { row(it, false, null) }
                    else listOf(row(101, true, "high")))
            }
        }
        val thread = api.threads(repo, 7).single()
        assertEquals(8, thread.line)
        assertEquals("Keep this thread body", thread.comments.single().body)
        assertEquals(CopilotSeverity.HIGH, thread.comments.single().copilotSeverity)
        assertTrue(thread.comments.single().isCopilotReview)
        assertTrue(requested.any { it.endsWith("page=2") })
    }

    @Test fun `missing metadata does not hide the review conversation`() {
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                if (endpoint == "graphql") return threadResponse()
                error("Metadata unavailable")
            }
        }
        val comment = api.threads(repo, 7).single().comments.single()
        assertEquals("Keep this thread body", comment.body)
        assertNull(comment.copilotSeverity)
        assertFalse(comment.isCopilotReview)
    }

    @Test fun `cache round trip preserves severity while old snapshots remain unspecified`() {
        val comment = ReviewComment(1, "c1", "copilot", "body", "", "", true, CopilotSeverity.MEDIUM)
        assertEquals(comment, json.fromJson(json.toJson(comment), ReviewComment::class.java))
        val old = json.toJsonTree(comment).asJsonObject.apply { remove("isCopilotReview"); remove("copilotSeverity") }
        val restored = json.fromJson(old, ReviewComment::class.java)
        assertFalse(restored.isCopilotReview)
        assertNull(restored.copilotSeverity)
    }
}
