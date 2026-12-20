package dev.prostacked.core

import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import kotlin.test.*

class PullRequestTimelineTest {
    @Test fun `mixed timeline schemas retain authors bodies and chronological order`() {
        val events = JsonParser.parseString("""[
          {"id":4,"event":"merged","actor":{"login":"maintainer"},"created_at":"2026-12-12T10:00:00Z","commit_id":"abcdef012345"},
          {"id":3,"event":"reviewed","user":{"login":"reviewer"},"submitted_at":"2026-12-11T10:00:00Z","state":"changes_requested","body":"Please guard null input."},
          {"event":"committed","sha":"1234567890ab","message":"Add authentication\n\nCommit details","author":{"name":"Alex","date":"2026-12-10T10:00:00Z"}},
          {"id":2,"event":"commented","user":{"login":"sam"},"created_at":"2026-12-10T11:00:00Z","body":"Looks good","html_url":"https://github.com/acme/app/pull/7#issuecomment-2"}
        ]""").asJsonArray.map { it.obj() }
        val result = PullRequestTimeline.parse(events)
        assertEquals(listOf("committed", "commented", "reviewed", "merged"), result.map { it.kind })
        assertEquals("Alex", result.first().author)
        assertTrue(result.first().title.contains("1234567 · Add authentication"))
        assertEquals("Please guard null input.", result[2].body)
        assertEquals("requested changes", result[2].title)
        assertEquals("maintainer", result.last().author)
    }
    @Test fun `committed events take the avatar of the linked GitHub user but keep the git author name`() {
        val events = listOf(objectOf("event" to "committed", "sha" to "abc", "author" to mapOf("name" to "Madu")),
            objectOf("event" to "committed", "sha" to "def", "author" to mapOf("name" to "Unlinked")))
        val linked = objectOf("login" to "thevictormadu", "avatar_url" to "https://avatars.githubusercontent.com/u/1?v=4")
        val result = PullRequestTimeline.parse(events, mapOf("abc" to linked))
        assertEquals(listOf("Madu", "Unlinked"), result.map { it.author })
        assertEquals(listOf("https://avatars.githubusercontent.com/u/1?v=4", null), result.map { it.avatarUrl })
    }
    @Test fun `missing users timestamps and new event kinds do not break a cached timeline`() {
        val result = PullRequestTimeline.parse(listOf(objectOf("event" to "future_event"), objectOf("event" to "review_requested", "requested_team" to mapOf("name" to "Backend"))))
        assertEquals("GitHub", result.first().author)
        assertEquals("future event", result.first().title)
        assertTrue(result.last().title.endsWith("Backend"))
        val cached = json.fromJson("""{"pr":{},"files":[],"threads":[],"conversation":[],"checks":[],"localHead":"head"}""", ReviewSnapshot::class.java)
        assertNull(cached.activity)
    }
}
