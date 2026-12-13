package dev.prostacked.ui

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import javax.imageio.ImageIO
import kotlin.test.*

class MarkdownImageLoadingTest {
    @Test fun `loads PNG and SVG and fails cleanly on missing images`() {
        val png = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="10"><rect width="16" height="10" fill="green"/></svg>""".toByteArray()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        for ((path, data, type) in listOf(Triple("/badge.png", png, "image/png"), Triple("/badge.svg", svg, "image/svg+xml"))) {
            server.createContext(path) { exchange ->
                exchange.responseHeaders.set("Content-Type", type)
                exchange.sendResponseHeaders(200, data.size.toLong())
                exchange.responseBody.use { it.write(data) }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertEquals(12, loadMarkdownImage("$base/badge.png")!!.getWidth(null))
            assertEquals(16, loadMarkdownImage("$base/badge.svg")!!.getWidth(null))
            assertTrue(runCatching { loadMarkdownImage("$base/missing") }.isFailure)
            assertFailsWith<IllegalArgumentException> { loadMarkdownImage("file:///private/image.png") }
        } finally { server.stop(0) }
    }
}
