package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class ReviewersTest {
    private val repo = Repository(Path.of("."), "acme", "app")
    private val pr = PullRequest(4, "Change", "", "author", "feature", "main", "head", "base", "open", false, "", "", repo.slug)

    @Test fun `directory paginates and combines users and teams without offering the author or bots`() {
        val requests = mutableListOf<String>()
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                requests.add(endpoint)
                return when {
                    endpoint.endsWith("requested_reviewers") -> objectOf("users" to listOf(objectOf("login" to "ALEX")), "teams" to listOf(objectOf("slug" to "qa")))
                    endpoint == "repos/acme/app" -> objectOf("owner" to objectOf("type" to "Organization"))
                    "collaborators" in endpoint && endpoint.endsWith("&page=1") -> json.toJsonTree(List(100) { objectOf("login" to "person$it", "type" to "User") })
                    "collaborators" in endpoint -> json.toJsonTree(listOf(objectOf("login" to "author"), objectOf("login" to "alex", "avatar_url" to "https://avatars.githubusercontent.com/u/7?v=4"), objectOf("login" to "bot", "type" to "Bot")))
                    "/teams?" in endpoint -> json.toJsonTree(listOf(objectOf("slug" to "alex", "name" to "Alex's team"), objectOf("slug" to "qa", "name" to "Quality Assurance")))
                    else -> error(endpoint)
                }
            }
        }
        val result = api.reviewers(repo, pr)
        assertTrue(result.warnings.isEmpty())
        assertEquals(103, result.reviewers.size)
        assertTrue(requests.any { "collaborators?per_page=100&page=2" in it })
        assertTrue(result.reviewers.none { it.login in setOf("author", "bot") })
        assertEquals("https://avatars.githubusercontent.com/u/7?v=4", result.reviewers.single { it.login == "alex" && !it.team }.avatarUrl)
        assertNull(result.reviewers.single { it.login == "qa" }.avatarUrl)
        assertTrue(result.reviewers.single { !it.team && it.login == "alex" }.requested)
        assertFalse(result.reviewers.single { it.team && it.login == "alex" }.requested)
        assertTrue(result.reviewers.single { it.login == "qa" }.requested)
    }

    @Test fun `personal repositories do not fetch teams and unavailable organization teams do not hide users`() {
        for (organization in listOf(false, true)) {
            var teamsRequested = false
            val api = object : GitHubGateway(repo.root, ProcessRunner()) {
                override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement = when {
                    endpoint.endsWith("requested_reviewers") -> objectOf("users" to emptyList<String>(), "teams" to emptyList<String>())
                    endpoint == "repos/acme/app" -> objectOf("owner" to objectOf("type" to if (organization) "Organization" else "User"))
                    "collaborators" in endpoint -> json.toJsonTree(listOf(objectOf("login" to "alex")))
                    "/teams?" in endpoint -> { teamsRequested = true; error("Forbidden") }
                    else -> error(endpoint)
                }
            }
            val result = api.reviewers(repo, pr)
            assertEquals(listOf("alex"), result.reviewers.map { it.login })
            assertEquals(organization, teamsRequested)
            assertEquals(organization, result.warnings.isNotEmpty())
        }
    }
}
