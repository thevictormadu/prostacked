package dev.prostacked.ui

import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import javax.imageio.ImageIO
import kotlin.test.*

class MarkdownImageLoadingTest {
    @Test fun `SVG badges render color and transparency without fetching nested images`() {
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/external.png") { exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
        try {
            val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="10">
                <rect width="8" height="10" fill="#0077ff"/>
                <image href="http://127.0.0.1:${server.address.port}/external.png" x="8" width="8" height="10"/>
            </svg>"""
            val image = assertNotNull(renderMarkdownSvg(svg.toByteArray()))
            assertEquals(0xff0077ff.toInt(), image.getRGB(3, 3))
            assertEquals(0, image.getRGB(12, 3))
            assertEquals(0, requests.get())
        } finally { server.stop(0) }
    }

    @Test fun `oversized SVG dimensions do not allocate a raster`() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="5000" height="4000"/>"""
        assertNull(renderMarkdownSvg(svg.toByteArray()))
    }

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
