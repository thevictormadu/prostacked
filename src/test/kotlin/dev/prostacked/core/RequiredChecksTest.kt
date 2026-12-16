package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class RequiredChecksTest {
    private val repo = Repository(Path.of("."), "acme", "app")
    private val queries = mutableListOf<String>()
    private val pages = ArrayDeque<JsonObject>()
    private val api = object : GitHubGateway(repo.root, ProcessRunner()) {
        override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
            if (endpoint != "graphql") return objectOf("number" to 7, "state" to "open", "head" to objectOf("sha" to "head"))
            queries.add(requireNotNull(body).str("query"))
            return objectOf("data" to objectOf("repository" to pages.removeFirst()))
        }
    }

    private fun summary(vararg nodes: JsonObject, more: Boolean = false, sha: String = "head", state: String = "FAILURE"): JsonObject {
        val contexts = objectOf("nodes" to nodes, "pageInfo" to objectOf("hasNextPage" to more, "endCursor" to "next"))
        val commit = objectOf("statusCheckRollup" to objectOf("state" to state, "contexts" to contexts))
        return objectOf("headRefOid" to sha, "mergeStateStatus" to "UNSTABLE", "reviewDecision" to "APPROVED",
            "commits" to objectOf("nodes" to listOf(objectOf("commit" to commit))))
    }

    private val optional = objectOf("isRequired" to false, "state" to "FAILURE")
    private val required = objectOf("isRequired" to true, "status" to "COMPLETED", "conclusion" to "SUCCESS")

    @Test fun `optional failures stay visible without blocking merge`() {
        pages.add(objectOf("pullRequest" to summary()))
        pages.add(objectOf("pr7" to summary(optional, required)))
        val pr = api.pull(repo, 7)
        assertEquals("FAILURE", pr.checksStatus)
        assertContains(queries.last(), "isRequired(pullRequestNumber:7)")
        assertNull(pr.mergeBlockedReason())
        assertNotNull(pr.copy(reviewDecision = "REVIEW_REQUIRED").mergeBlockedReason())
        assertNotNull(pr.copy(mergeable = "blocked").mergeBlockedReason())
    }

    @Test fun `a required failure on the next page blocks only that PR`() {
        pages.add(objectOf("pr7" to summary(optional, more = true), "pr8" to summary(optional)))
        pages.add(objectOf("pr7" to summary(objectOf("isRequired" to true, "state" to "ERROR"))))
        assertEquals(setOf(8), api.optionalCheckIssues(repo, mapOf(7 to summary(), 8 to summary())))
        assertContains(queries.last(), "after:\"next\"")
    }

    @Test fun `pending required jobs stale heads incomplete data and lookup failures cannot unlock merging`() {
        for (page in listOf(summary(optional, objectOf("isRequired" to true, "status" to "IN_PROGRESS")),
            summary(optional, sha = "new"), summary(optional, objectOf("state" to "FAILURE")), summary())) {
            pages.add(objectOf("pr7" to page))
            assertTrue(api.optionalCheckIssues(repo, mapOf(7 to summary())).isEmpty())
        }
        assertTrue(api.optionalCheckIssues(repo, mapOf(7 to summary())).isEmpty())
    }

    @Test fun `optional running check with successful required status can merge`() {
        val pending = summary(objectOf("isRequired" to false, "status" to "IN_PROGRESS"),
            objectOf("isRequired" to true, "state" to "SUCCESS"), state = "PENDING")
        pages.add(objectOf("pullRequest" to pending))
        pages.add(objectOf("pr7" to pending))
        assertNull(api.pull(repo, 7).mergeBlockedReason())
    }
}
