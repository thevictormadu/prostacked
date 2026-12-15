package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class PullRequestFilterTest {
    private fun pr(number: Int, state: String = "open") = PullRequest(number, "Improve sign in $number", "", "alex", "feature/auth", "main", "head", "base",
        state, false, "", "", "acme/app", labels = listOf("backend"), assignees = listOf("me"))

    @Test fun `filters compose instead of replacing each other`() {
        val rows = listOf(pr(1), pr(2).copy(author = "sam"), pr(3).copy(labels = listOf("frontend")), pr(4, "merged"), pr(5).copy(assignees = listOf("sam")))
        val filters = PullRequestFilter(query = "sign auth", author = "alex", label = "backend", assignee = "me")
        assertEquals(listOf(1), filters.apply(rows, "me").map { it.number })
    }

    @Test fun `draft and review filters preserve open and ready semantics`() {
        val rows = listOf(pr(1).copy(draft = true), pr(2).copy(reviewDecision = "APPROVED", checksStatus = "SUCCESS", mergeable = "clean"),
            pr(4).copy(reviewDecision = "APPROVED", checksStatus = "SUCCESS", mergeable = "dirty"),
            pr(3, "merged").copy(reviewDecision = "APPROVED", checksStatus = "SUCCESS"))
        assertEquals(listOf(1), PullRequestFilter(state = PullRequestState.DRAFT).apply(rows, "me").map { it.number })
        assertEquals(listOf(2), PullRequestFilter(state = PullRequestState.ALL, review = PullRequestReview.READY).apply(rows, "me").map { it.number })
    }

    @Test fun `sort places unknown comment counts last and old cached fields remain usable`() {
        val old = json.fromJson(json.toJsonTree(pr(1)).asJsonObject.apply {
            listOf("createdAt", "updatedAt", "commentCount", "labels", "assignees").forEach(::remove)
        }, PullRequest::class.java)
        val rows = listOf(old, pr(2).copy(commentCount = 0), pr(3).copy(commentCount = 9))
        assertEquals(listOf(3, 2, 1), PullRequestFilter(sort = PullRequestSort.COMMENTS).apply(rows, "me").map { it.number })
        assertEquals(listOf(2, 3), PullRequestFilter(label = "backend").apply(rows, "me").map { it.number })
    }

    @Test fun `list metadata comes from REST and total comments from the summary without per PR requests`() {
        val endpoints = mutableListOf<String>()
        val gateway = object : GitHubGateway(Path.of("."), ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                endpoints.add(endpoint)
                return JsonParser.parseString(if (endpoint == "graphql") """{"data":{"repository":{"pullRequests":{"nodes":[{"number":7,"totalCommentsCount":12,"headRefOid":"stale","mergeStateStatus":"CLEAN"}],"pageInfo":{"hasNextPage":false}}}}}"""
                else """[{"number":7,"title":"Sign in","state":"open","user":{"login":"alex"},"head":{"ref":"auth","sha":"current"},"base":{"ref":"main"},"created_at":"2026-12-01T09:00:00Z","updated_at":"2026-12-12T09:00:00Z","labels":[{"name":"backend"}],"assignees":[{"login":"me"}]}]""")
            }
        }
        val row = gateway.pulls(Repository(Path.of("."), "acme", "app")).single()
        assertEquals("unknown", row.mergeable)
        assertEquals(12, row.commentCount)
        assertEquals("2026-12-01T09:00:00Z", row.createdAt)
        assertEquals(listOf("backend"), row.labels)
        assertEquals(listOf("me"), row.assignees)
        assertEquals(2, endpoints.size)
    }
}
