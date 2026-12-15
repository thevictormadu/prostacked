package dev.prostacked.core

import com.google.gson.JsonObject
import java.nio.file.Path
import java.util.Base64
import org.junit.jupiter.api.Test
import kotlin.test.*

class SuggestionCommitTest {
    private val anchor = LineAnchor("head", "a.kt", DiffSide.RIGHT, 2, 2)
    @Test fun `retain CRLF and final newline policy for replacements and deletions`() {
        assertEquals("a\r\nx\r\ny\r\nc", applySuggestion("a\r\nb\r\nc", anchor, "b", "x\ny\n"))
        assertEquals("a\n", applySuggestion("a\nb\n", anchor, "b", ""))
        assertEquals("a\n\n", applySuggestion("a\nb\n", anchor, "b", "\n"))
        assertEquals("a\n", applySuggestion("a\nb", anchor, "b", ""))
        assertFails { applySuggestion("a\nc", anchor, "b", "x\n") }
        assertFails { applySuggestion("a\nb", anchor, "b", "b\n") }
        assertFails { applySuggestion("a\nb", anchor.copy(side = DiffSide.LEFT), "b", "x\n") }
    }

    @Test fun `mutation targets only the confirmed head and refuses stale comment or commit`() {
        val pr = PullRequest(1, "", "", "me", "feature", "main", "head", "base", "open", false, "", "pr", "owner/repo")
        val comment = ReviewComment(1, "comment", "me", "suggestion", "", "")
        var head = "other"
        var currentBody = comment.body
        var line = 2
        val writes = mutableListOf<JsonObject>()
        val api = object : GitHubGateway(Path.of("."), ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonObject {
                if (body!!.str("query").startsWith("mutation")) {
                    writes.add(body.child("variables").child("input"))
                    return objectOf("data" to objectOf("createCommitOnBranch" to objectOf("commit" to objectOf("oid" to "new"))))
                }
                val blob = objectOf("text" to "a\nb\n", "byteSize" to 4)
                val target = objectOf("oid" to head, "file" to objectOf("mode" to 33188, "object" to blob))
                val ref = objectOf("id" to "branch", "name" to "feature", "target" to target,
                    "repository" to objectOf("nameWithOwner" to "owner/repo"))
                return objectOf("data" to objectOf("pr" to objectOf("state" to "OPEN", "headRef" to ref),
                    "comment" to objectOf("body" to currentBody, "path" to anchor.path, "line" to line,
                        "pullRequest" to objectOf("id" to pr.nodeId))))
            }
        }
        fun commit() = api.commitSuggestion(pr, anchor, comment, "b", "x\n", "Update", Cancellation())
        assertFails { commit() }
        head = "head"
        currentBody = "edited"
        assertFails { commit() }
        assertTrue(writes.isEmpty())
        currentBody = comment.body
        line = 3
        assertFails { commit() }
        assertTrue(writes.isEmpty())
        line = 2
        commit()
        val input = writes.single()
        assertEquals("head", input.str("expectedHeadOid"))
        assertEquals("branch", input.child("branch").str("id"))
        val file = input.child("fileChanges").items("additions").single()
        assertEquals("a.kt", file.str("path"))
        assertEquals("a\nx\n", String(Base64.getDecoder().decode(file.str("contents"))))
    }
}
