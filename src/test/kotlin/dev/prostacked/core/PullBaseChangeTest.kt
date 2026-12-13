package dev.prostacked.core

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class PullBaseChangeTest {
    @Test fun `base update leaves title and body untouched`() {
        var request: Triple<String, String, JsonObject?>? = null
        val api = object : GitHubGateway(Path.of("."), ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: JsonObject?): JsonElement {
                request = Triple(endpoint, method, body)
                return JsonObject()
            }
        }
        api.changePullBase(Repository(Path.of("."), "owner", "repo"), 8, "release/next")
        assertEquals("repos/owner/repo/pulls/8", request!!.first)
        assertEquals("PATCH", request!!.second)
        assertEquals(JsonParser.parseString("""{"base":"release/next"}"""), request!!.third)
    }
}
