package dev.prostacked.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.*
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.WeakHashMap
import javax.imageio.ImageIO
import javax.net.ssl.HttpsURLConnection
import javax.swing.Icon
import javax.swing.SwingUtilities

private const val DAY = 86_400_000L
private const val LIMIT = 256 * 1024

internal fun avatarSource(url: String?): String? {
    val uri = runCatching { URI(url ?: return null) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawAuthority != "avatars.githubusercontent.com") return null
    if (!uri.rawPath.matches(Regex("/(?:u|in|b)/[0-9]+"))) return null
    val version = uri.rawQuery?.split('&')?.firstOrNull { it.matches(Regex("v=[0-9]+")) }
    return "https://avatars.githubusercontent.com${uri.rawPath}?s=48" + (version?.let { "&$it" } ?: "")
}

private fun downloadAvatar(source: String): ByteArray {
    val connection = URI(source).toURL().openConnection() as HttpsURLConnection
    return try {
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 4000
        connection.readTimeout = 4000
        check(connection.responseCode == 200)
        connection.inputStream.use { it.readNBytes(LIMIT + 1) }
    } finally { connection.disconnect() }
}

internal class AvatarStore(private val directory: Path, private val download: (String) -> ByteArray = ::downloadAvatar) {
    private fun decode(bytes: ByteArray): BufferedImage? = runCatching {
        require(bytes.size in 1..LIMIT)
        ImageIO.createImageInputStream(bytes.inputStream()).use { stream ->
            val reader = ImageIO.getImageReaders(stream).next()
            try {
                reader.input = stream
                require(reader.getWidth(0) in 1..256 && reader.getHeight(0) in 1..256)
                reader.read(0)
            } finally { reader.dispose() }
        }
    }.getOrNull()

    fun load(source: String): BufferedImage? {
        val key = MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = directory.resolve("$key.img")
        val cached = runCatching { decode(Files.newInputStream(file).use { it.readNBytes(LIMIT + 1) }) }.getOrNull()
        if (cached != null && file.toFile().lastModified() > System.currentTimeMillis() - 7 * DAY) return cached
        val bytes = runCatching { download(source) }.getOrNull() ?: return cached
        val image = decode(bytes) ?: return cached
        runCatching {
            Files.createDirectories(directory)
            Files.write(file, bytes)
            directory.toFile().listFiles { f -> f.extension == "img" }?.let { files ->
                if (files.size > 512) files.sortedBy { it.lastModified() }.take(64).forEach { it.delete() }
            }
        }
        return image
    }
}

@Service(Service.Level.APP)
internal class AvatarCache(private val scope: CoroutineScope) {
    private val workers = Dispatchers.IO.limitedParallelism(3)
    private val store by lazy { AvatarStore(Path.of(PathManager.getSystemPath(), "prostacked", "avatars")) }
    private data class Entry(val image: BufferedImage?, val expires: Long)
    private val images = LinkedHashMap<String, Entry>(128, .75f, true)
    private val waiting = mutableMapOf<String, WeakHashMap<Component, Boolean>>()

    // All maps are confined to the EDT. Repaint the list itself for recycled cell renderers.
    fun image(source: String, owner: Component): BufferedImage? {
        val old = images[source]
        if (old != null && old.expires > System.currentTimeMillis()) return old.image
        val listeners = waiting.getOrPut(source) { WeakHashMap() }
        val start = listeners.isEmpty()
        listeners[owner] = true
        if (start) scope.launch(workers) {
            val loaded = runCatching { store.load(source) }.getOrNull()
            SwingUtilities.invokeLater {
                images[source] = Entry(loaded, System.currentTimeMillis() + if (loaded == null) 300_000L else DAY)
                if (images.size > 256) images.remove(images.keys.first())
                waiting.remove(source)?.keys?.forEach { it.repaint() }
            }
        }
        return old?.image
    }
}

internal fun githubAvatar(author: String, url: String?, owner: Component? = null): Icon? {
    if (author.isBlank()) return null
    val source = avatarSource(url)
    return object : Icon {
        override fun getIconWidth() = JBUI.scale(16)
        override fun getIconHeight() = iconWidth
        override fun paintIcon(c: Component, g: Graphics, x: Int, y: Int) {
            val target = owner ?: c
            val image = if (source != null && target.isShowing && SwingUtilities.isEventDispatchThread())
                ApplicationManager.getApplication()?.getService(AvatarCache::class.java)?.image(source, target) else null
            val canvas = g.create() as Graphics2D
            try {
                canvas.translate(x, y)
                canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                canvas.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                val size = iconWidth
                canvas.paint = if (image != null) TexturePaint(image, Rectangle(size, size)) else Color(0x586880)
                canvas.fill(Ellipse2D.Double(0.0, 0.0, size.toDouble(), size.toDouble()))
                if (image == null) {
                    canvas.color = Color.WHITE
                    canvas.font = canvas.font.deriveFont(Font.BOLD, size * 0.62f)
                    val letter = author.take(1).uppercase()
                    val metrics = canvas.fontMetrics
                    canvas.drawString(letter, (size - metrics.stringWidth(letter)) / 2, (size + metrics.ascent - metrics.descent) / 2)
                }
            } finally { canvas.dispose() }
        }
    }
}

/** Avatar for a user, or the team icon for a team. */
internal fun personIcon(login: String, url: String?, team: Boolean, owner: Component? = null): Icon? =
    if (team) com.intellij.icons.AllIcons.Nodes.ModuleGroup else githubAvatar(login, url, owner)

/** A check column before the avatar, so selection stays visible in icon-driven popups. */
internal fun checkedAvatar(selected: Boolean, avatar: Icon?): Icon = com.intellij.ui.RowIcon(2).apply {
    setIcon(if (selected) com.intellij.icons.AllIcons.Actions.Checked else com.intellij.util.ui.EmptyIcon.ICON_16, 0)
    setIcon(avatar ?: com.intellij.util.ui.EmptyIcon.ICON_16, 1)
}

/** Up to [max] overlapping avatars for a compact summary of chosen people. */
internal fun avatarStack(icons: List<Icon>, max: Int = 3): Icon? {
    val shown = icons.take(max).ifEmpty { return null }
    return object : Icon {
        private val step get() = JBUI.scale(11)
        override fun getIconWidth() = shown.first().iconWidth + step * (shown.size - 1)
        override fun getIconHeight() = shown.maxOf { it.iconHeight }
        override fun paintIcon(c: Component, g: Graphics, x: Int, y: Int) {
            // Later avatars sit under earlier ones; a ring in the background colour separates them.
            shown.indices.reversed().forEach { i ->
                val left = x + i * step
                val icon = shown[i]
                val ring = g.create() as Graphics2D
                try {
                    ring.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    ring.color = c.background ?: com.intellij.util.ui.UIUtil.getPanelBackground()
                    val pad = JBUI.scale(1)
                    ring.fill(Ellipse2D.Double((left - pad).toDouble(), (y - pad).toDouble(), (icon.iconWidth + 2 * pad).toDouble(), (icon.iconHeight + 2 * pad).toDouble()))
                } finally { ring.dispose() }
                icon.paintIcon(c, g, left, y)
            }
        }
    }
}
