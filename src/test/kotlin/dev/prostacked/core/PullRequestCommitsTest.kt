package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import java.nio.file.Path
import java.util.Base64
import kotlin.test.*

class PullRequestCommitsTest {
    private val repo = Repository(Path.of("/tmp"), "acme", "app")
    @Test fun `commit file pagination preserves parent rename and complete file list`() {
        val calls = mutableListOf<String>()
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                calls.add(endpoint)
                val files = when {
                    endpoint.endsWith("&page=1") -> (1..100).map { objectOf("filename" to "file$it", "status" to "modified") }
                    endpoint.endsWith("&page=2") -> listOf(objectOf("filename" to "new.txt", "previous_filename" to "old.txt", "status" to "renamed"))
                    else -> emptyList()
                }
                return objectOf("parents" to listOf(objectOf("sha" to "parent"), objectOf("sha" to "other-parent")), "files" to files)
            }
        }
        val result = PullRequestCommits(api, repo).changes(CreationCommit("head", "Title", "Author", ""))
        assertEquals("parent", result.beforeSha); assertEquals(101, result.files.size)
        assertEquals("old.txt", result.files.last().previousPath)
        assertTrue(calls.any { "page=2" in it })
    }
    @Test fun `historical content uses previous path and handles added removed and root files`() {
        val calls = mutableListOf<String>()
        val api = object : GitHubGateway(repo.root, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                calls.add(endpoint)
                return objectOf("encoding" to "base64", "content" to Base64.getEncoder().encodeToString(endpoint.toByteArray()))
            }
        }
        val reader = PullRequestCommits(api, repo)
        val preview = CreationDiffPreview("parent", "head", emptyList())
        val renamed = ChangedFile("new.txt", "old.txt", "renamed", 1, 1, null)
        val pair = reader.content(preview, renamed)
        assertTrue(pair.first.contains("old.txt?ref=parent")); assertTrue(pair.second.contains("new.txt?ref=head"))
        calls.clear()
        assertEquals("", reader.content(preview, renamed.copy(status = "added")).first)
        assertEquals(1, calls.size)
        calls.clear()
        assertEquals("", reader.content(preview, renamed.copy(status = "removed")).second)
        assertEquals(1, calls.size)
        calls.clear()
        assertEquals("", reader.content(preview.copy(beforeSha = null), renamed).first)
        assertEquals(1, calls.size)
    }
}
