package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class BaseBranchPullRequestTest {
    private fun pr(number: Int, state: String = "open", repository: String = "acme/app", head: String = "feature/base") =
        PullRequest(number, "PR $number", "", "alex", head, "main", "head", "base", state, false, "", "", repository)

    @Test fun `base navigation excludes forks current PR and unrelated branches and prefers open reviews`() {
        val open = pr(3)
        val candidates = listOf(pr(10, repository = "fork/app"), pr(9, head = "feature/other"), pr(8), pr(7, "merged"), open)
        assertEquals(open, baseBranchPullRequest("ACME/app", "feature/base", 8, candidates))
        assertNull(baseBranchPullRequest("acme/app", "main", 8, candidates))
        assertEquals(7, baseBranchPullRequest("acme/app", "feature/base", 8, listOf(pr(6, "closed"), pr(7, "merged")))?.number)
    }

    @Test fun `branch lookup includes historical PRs and encodes the head query without adding search parameters`() {
        val repo = Repository(Path.of("."), "acme", "app")
        val branch = "feature/base&other=value"
        var requested = ""
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                requested = endpoint
                return json.toJsonTree(listOf(objectOf("number" to 3, "state" to "closed", "title" to "Old PR",
                    "head" to objectOf("ref" to branch, "repo" to objectOf("full_name" to repo.slug)),
                    "base" to objectOf("ref" to "main"))))
            }
        }
        assertEquals(3, api.pullForBranch(repo, branch, 8)?.number)
        assertEquals("repos/acme/app/pulls?state=all&head=acme%3Afeature%2Fbase%26other%3Dvalue&sort=updated&direction=desc&per_page=100&page=1", requested)
    }
}
