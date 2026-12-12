package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class ViewedFilesTest {
    private val repo = Repository(Path.of("."), "acme", "app")
    private fun api(fail: Boolean = false, head: String = "head") = object : GitHubGateway(repo.root, ProcessRunner()) {
        override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
            if (endpoint != "graphql") return JsonParser.parseString("""[{"filename":"a.cs","status":"modified"},{"filename":"b.cs","status":"modified"},{"filename":"c.cs","status":"modified"}]""")
            if (fail) error("Offline")
            val second = body!!.child("variables").str("cursor") == "next"
            val nodes = if (second) listOf(objectOf("path" to "c.cs", "viewerViewedState" to "DISMISSED"))
                else listOf(objectOf("path" to "a.cs", "viewerViewedState" to "VIEWED"), objectOf("path" to "b.cs", "viewerViewedState" to "UNVIEWED"))
            return objectOf("data" to objectOf("repository" to objectOf("pullRequest" to objectOf("headRefOid" to head,
                "files" to objectOf("nodes" to nodes, "pageInfo" to objectOf("hasNextPage" to !second, "endCursor" to if (second) null else "next"))))))
        }
    }

    @Test fun `viewed status loads all pages and respects dismissed reviews`() {
        val files = api().files(repo, 7, "head")
        assertEquals(listOf(true, false, false), files.map { it.viewed })
    }

    @Test fun `unavailable or stale viewed status is unknown rather than unviewed`() {
        assertTrue(api(fail = true).files(repo, 7, "head").all { it.viewed == null })
        assertTrue(api(head = "new-head").files(repo, 7, "head").all { it.viewed == null })
    }

    @Test fun `viewed flags survive cache serialization and older caches remain unknown`() {
        val files = api().files(repo, 7, "head")
        val restored = files.map { json.fromJson(json.toJson(it), ChangedFile::class.java) }
        assertEquals(files, restored)
        val old = json.toJsonTree(files.first()).asJsonObject.apply { remove("viewed") }
        assertNull(json.fromJson(old, ChangedFile::class.java).viewed)
    }
}
