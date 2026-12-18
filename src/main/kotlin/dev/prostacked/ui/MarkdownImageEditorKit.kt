package dev.prostacked.ui

import dev.prostacked.shaded.jsvg.parser.LoaderContext
import dev.prostacked.shaded.jsvg.parser.SVGLoader
import dev.prostacked.shaded.jsvg.parser.resources.ResourcePolicy
import java.awt.Graphics
import java.awt.Image
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.image.BufferedImage
import kotlin.math.ceil
import java.net.URI
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import javax.swing.text.*
import javax.swing.text.html.*

/** Fetch images away from the event thread; Swing's default image view cannot display SVG badges. */
internal class MarkdownImageEditorKit : HTMLEditorKit() {
    override fun getViewFactory(): ViewFactory = object : HTMLFactory() {
        override fun create(element: Element): View {
            if (element.attributes.getAttribute(StyleConstants.NameAttribute) == HTML.Tag.IMG) return RemoteMarkdownImage(element)
            val view = super.create(element)
            // Long paths and code identifiers must not impose an unbreakable minimum
            // width on a paragraph or list item. GlyphView still prefers word breaks,
            // but can split a long run when it cannot fit in the available width.
            return if (view is InlineView) object : InlineView(element) {
                override fun getMinimumSpan(axis: Int): Float = if (axis == X_AXIS) 0f else super.getMinimumSpan(axis)
            } else view
        }
    }
}

private val imageWorkers = Executors.newFixedThreadPool(2) { task ->
    Thread(task, "ProStacked comment images").apply { isDaemon = true }
}

internal fun loadMarkdownImage(source: String): Image? {
    val uri = URI(source)
    require(uri.scheme in setOf("https", "http") && uri.host != null)
    val connection = uri.toURL().openConnection().apply { connectTimeout = 5000; readTimeout = 5000 }
    val bytes = connection.getInputStream().use { it.readNBytes(5 * 1024 * 1024 + 1) }
    require(bytes.size <= 5 * 1024 * 1024) { "Image is too large" }
    val svg = connection.contentType?.contains("svg", true) == true || uri.path.endsWith(".svg", true)
    return if (svg) renderMarkdownSvg(bytes) else ImageIO.read(bytes.inputStream())
}

internal fun renderMarkdownSvg(bytes: ByteArray): BufferedImage? {
    // Markdown is remote content. Do not let an SVG load referenced files or URLs.
    val context = LoaderContext.builder().externalResourcePolicy(ResourcePolicy.DENY_ALL).build()
    val document = SVGLoader().load(bytes.inputStream(), null, context) ?: return null
    val size = document.size()
    val width = ceil(size.width).toInt()
    val height = ceil(size.height).toInt()
    // The download limit alone doesn't bound the memory used by a rasterized SVG.
    if (width <= 0 || height <= 0 || width.toLong() * height > 8_000_000) return null
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        document.render(null, graphics)
    } finally {
        graphics.dispose()
    }
    return image
}

private class RemoteMarkdownImage(element: Element) : View(element) {
    private val alt = element.attributes.getAttribute(HTML.Attribute.ALT)?.toString() ?: "Image"
    private var image: Image? = null
    private var started = false
    private var availableWidth = 600f
    private fun start() {
        if (started) return
        started = true
        val source = element.attributes.getAttribute(HTML.Attribute.SRC)?.toString() ?: return
        CompletableFuture.supplyAsync({ runCatching { loadMarkdownImage(source) }.getOrNull() }, imageWorkers)
            .thenAccept { loaded -> SwingUtilities.invokeLater {
                image = loaded
                preferenceChanged(null, true, true)
                container?.revalidate(); container?.repaint()
            } }
    }
    private fun size(): Pair<Float, Float> {
        val current = image ?: return (alt.length * 8f + 12f).coerceAtMost(availableWidth) to 20f
        val width = element.attributes.getAttribute(HTML.Attribute.WIDTH)?.toString()?.toFloatOrNull() ?: current.getWidth(null).toFloat()
        val height = element.attributes.getAttribute(HTML.Attribute.HEIGHT)?.toString()?.toFloatOrNull() ?: current.getHeight(null).toFloat()
        val scale = minOf(1f, availableWidth / width.coerceAtLeast(1f))
        return width * scale to height * scale
    }
    private val trailingGap: Float get() = com.intellij.util.ui.JBUI.scale(6).toFloat()
    override fun getPreferredSpan(axis: Int): Float {
        start()
        return if (axis == X_AXIS) size().first + trailingGap else size().second
    }
    override fun getAlignment(axis: Int): Float {
        if (axis != Y_AXIS) return super.getAlignment(axis)
        // Inline text uses its baseline; View's default midpoint puts icons below the text.
        val font = (document as? StyledDocument)?.getFont(attributes) ?: container?.font
        val metrics = font?.let { container?.getFontMetrics(it) }
        val height = size().second.coerceAtLeast(1f)
        return if (metrics == null) 0.85f
        else (0.5f + (metrics.ascent - metrics.descent) / (2f * height)).coerceIn(0f, 1f)
    }
    override fun getMinimumSpan(axis: Int): Float = if (axis == X_AXIS) 0f else getPreferredSpan(axis)
    override fun setSize(width: Float, height: Float) { availableWidth = ((container?.width ?: 640) - 40).toFloat().coerceIn(1f, 600f) }
    override fun paint(g: Graphics, allocation: Shape) {
        start()
        val bounds = allocation.bounds
        val (width, height) = size()
        image?.let { g.drawImage(it, bounds.x, bounds.y, width.toInt(), height.toInt(), null) }
            ?: run { g.color = container?.foreground ?: java.awt.Color.GRAY; g.drawString(alt, bounds.x, bounds.y + g.fontMetrics.ascent) }
    }
    override fun modelToView(pos: Int, a: Shape, bias: Position.Bias): Shape = a.bounds
    override fun viewToModel(x: Float, y: Float, a: Shape, bias: Array<Position.Bias>): Int { bias[0] = Position.Bias.Forward; return startOffset }
}
