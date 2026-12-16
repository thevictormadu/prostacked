package dev.prostacked.core

import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** Explicitly selected local context. Never uploaded to GitHub or interpreted as tool instructions. */
data class ReviewAttachment(val path: Path, val name: String, val text: String?) {
    companion object {
        fun read(path: Path): ReviewAttachment {
            require(Files.isRegularFile(path) && Files.isReadable(path)) { "The attached context file is missing or unreadable. Replace or remove the attachment." }
            val native = path.fileName.toString().substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif", "pdf", "docx")
            val limit = if (native) 10L * 1024 * 1024 else 512L * 1024
            require(Files.size(path) <= limit) { "Context file is too large. Use text up to 512 KB, or an image/document up to 10 MB." }
            if (native) return ReviewAttachment(path.toAbsolutePath(), path.fileName.toString(), null)
            val bytes = Files.newInputStream(path).use { it.readNBytes(limit.toInt() + 1) }
            require(bytes.size <= limit && bytes.none { it == 0.toByte() }) { "Choose a UTF-8 text file, image, PDF, or Word document." }
            val text = runCatching { StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
                .getOrElse { error("Context text must be UTF-8. Export the ticket or brief as Markdown or text.") }
            return ReviewAttachment(path.toAbsolutePath(), path.fileName.toString(), text)
        }
    }
}

data class PublishedReviewFile(val path: String, val content: String?, val revision: String, val unavailable: String? = null)

/** Limits determine batch sizes, never which changed files receive review. Files are never sliced. */
internal fun reviewBatches(files: List<PublishedReviewFile>, maxFiles: Int, targetCharacters: Int): List<List<PublishedReviewFile>> {
    require(maxFiles > 0 && targetCharacters > 0)
    val batches = mutableListOf<List<PublishedReviewFile>>()
    var current = mutableListOf<PublishedReviewFile>(); var length = 0
    files.filter { it.content != null }.forEach { file ->
        val size = file.content!!.length
        if (current.isNotEmpty() && (current.size >= maxFiles || length + size > targetCharacters)) {
            batches.add(current); current = mutableListOf(); length = 0
        }
        current.add(file); length += size
    }
    if (current.isNotEmpty()) batches.add(current)
    return batches
}

/** Flatten folders once so later additions are never silently included in saved PR context. */
internal fun reviewContextFiles(selected: List<Path>, project: Path?, existing: List<String>): List<String> {
    val root = project?.toRealPath()
    val paths = existing.toMutableSet()
    fun add(file: Path) {
        val path = file.toRealPath()
        require(root == null || path.startsWith(root)) { "Choose a file inside this project." }
        if (!paths.add(path.toString())) return
        require(paths.size <= 20) { "Select up to 20 context files. Choose a smaller folder." }
        runCatching { ReviewAttachment.read(path) }.getOrElse { error("${path.fileName} — ${it.message}") }
    }
    for (item in selected) {
        val path = item.toRealPath()
        if (!Files.isDirectory(path)) { add(path); continue }
        require(root != null && path.startsWith(root)) { "Choose a folder inside this project." }
        var count = 0
        Files.walk(path).use { stream ->
            stream.filter { Files.isRegularFile(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                path.relativize(it).none { part -> part.toString().startsWith(".") } }
                .forEach { add(it); count++ }
        }
        require(count > 0) { "No visible files found in ${path.fileName}." }
    }
    return paths.toList()
}
