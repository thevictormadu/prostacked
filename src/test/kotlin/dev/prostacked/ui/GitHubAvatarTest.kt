package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.JLabel
import kotlin.test.*

class GitHubAvatarTest {
    private val url = "https://avatars.githubusercontent.com/u/42?v=4"
    @TempDir lateinit var directory: Path

    @Test fun `REST and GraphQL sizes use one trusted cache source`() {
        assertEquals("https://avatars.githubusercontent.com/u/42?s=48&v=4", avatarSource(url))
        assertEquals(avatarSource(url), avatarSource("$url&s=120"))
        assertNull(avatarSource("https://avatars.githubusercontent.com@elsewhere.test/u/42"))
        assertNull(avatarSource("http://avatars.githubusercontent.com/u/42"))
        assertNull(avatarSource("file:///tmp/42"))
        assertNull(avatarSource(null))
    }

    @Test fun `disk cache survives a new loader and failed refresh`() {
        val bytes = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(48, 48, BufferedImage.TYPE_INT_RGB), "png", this)
        }.toByteArray()
        val source = requireNotNull(avatarSource(url))
        assertEquals(48, AvatarStore(directory) { bytes }.load(source)?.width)
        var attempts = 0
        val offline = AvatarStore(directory) { attempts++; error("offline") }
        assertEquals(48, offline.load(source)?.width)
        assertEquals(0, attempts)
        assertTrue(directory.toFile().listFiles()!!.single().setLastModified(1))
        assertEquals(48, offline.load(source)?.width)
        assertEquals(1, attempts)
        assertNull(AvatarStore(directory) { byteArrayOf(1, 2) }.load(source.replace("42", "43")))
    }

    @Test fun `missing pictures paint a round initial without network access`() {
        val avatar = assertNotNull(githubAvatar("alex", null))
        val image = BufferedImage(avatar.iconWidth, avatar.iconHeight, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        avatar.paintIcon(JLabel(), graphics, 0, 0)
        graphics.dispose()
        assertEquals(0, image.getRGB(0, 0))
        assertNotEquals(0, image.getRGB(image.width / 2, image.height / 2))
    }

    @Test fun `PR and comment queries preserve avatar URLs into comment rows`() {
        val repo = Repository(directory, "org", "app")
        val user = objectOf("login" to "alex", "avatar_url" to url)
        val thread = objectOf("id" to "thread", "path" to "checkout.py", "comments" to objectOf(
            "nodes" to listOf(objectOf("author" to objectOf("login" to "alex", "avatarUrl" to url)))))
        val gateway = object : GitHubGateway(directory, ProcessRunner()) {
            override fun api(endpoint: String, method: String, body: com.google.gson.JsonObject?): com.google.gson.JsonElement =
                when {
                    endpoint == "graphql" && body?.str("query")?.contains("reviewThreads") != true -> objectOf("data" to objectOf())
                    endpoint == "graphql" -> {
                        assertContains(requireNotNull(body).str("query"), "avatarUrl(size: 48)")
                        objectOf("data" to objectOf("repository" to objectOf("pullRequest" to objectOf(
                            "reviewThreads" to objectOf("nodes" to listOf(thread))))))
                    }
                    else -> json.toJsonTree(listOf(objectOf("user" to user, "number" to 7)))
                }
        }
        val pr = gateway.pulls(repo).single()
        assertEquals(url, pr.avatarUrl)
        val snapshot = ReviewSnapshot(pr, emptyList(), gateway.threads(repo, 7), gateway.conversation(repo, 7), emptyList(), "")
        assertEquals(listOf(url, url), publishedCommentEntries(snapshot).map { it.avatarUrl })
    }

    @Test fun `reviewers and activity use the correct GitHub identity`() {
        val user = objectOf("login" to "alex", "avatar_url" to url)
        val review = objectOf("user" to user, "state" to "APPROVED", "event" to "reviewed")
        assertEquals(url, reviewerStatuses(listOf(review)).single().avatarUrl)
        assertEquals(url, PullRequestTimeline.parse(listOf(review)).single().avatarUrl)
        review.add("actor", objectOf("login" to "bot", "avatar_url" to "other"))
        assertEquals("other", PullRequestTimeline.parse(listOf(review)).single().avatarUrl)
    }
}
