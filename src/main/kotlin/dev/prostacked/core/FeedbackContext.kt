package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path

/** Complete changed-file sources plus an index for read-only exploration of related repository code. */
internal class FeedbackContext(private val root: Path, private val runner: ProcessRunner) {
    fun build(snapshot: ReviewSnapshot, cancel: Cancellation): String {
        fun git(vararg args: String) = runner.run(root, listOf("git") + args, cancellation = cancel)
        val paths = git("ls-files", "-z").checked("Index repository context").split('\u0000').filter(String::isNotBlank)
        fun allowed(path: String): Boolean {
            val relative = Path.of(path)
            return !relative.isAbsolute && relative.none { it.toString() in setOf("..", ".git", ".idea", "node_modules", "vendor") } &&
                !relative.fileName.toString().let { it == ".env" || it.startsWith(".env.") || it.endsWith(".pem") || it.endsWith(".key") }
        }
        val index = paths.filter(::allowed)
        val published = snapshot.files.map { file ->
            cancel.check()
            val revision = if (file.status == "removed") snapshot.pr.baseSha else snapshot.pr.headSha
            val path = if (file.status == "removed") file.previousPath ?: file.path else file.path
            if (!allowed(path)) PublishedReviewFile(file.path, null, revision, "not a source-context path") else {
                val size = git("cat-file", "-s", "$revision:$path")
                if (size.code != 0) PublishedReviewFile(file.path, null, revision, "published Git object unavailable")
                else if ((size.stdout.trim().toLongOrNull() ?: Long.MAX_VALUE) > 2_000_000) PublishedReviewFile(file.path, null, revision, "larger than 2 MB")
                else {
                    val blob = git("show", "$revision:$path").checked("Read published source")
                    if ('\u0000' in blob) PublishedReviewFile(file.path, null, revision, "binary file") else PublishedReviewFile(file.path, blob, revision)
                }
            }
        }
        val local = snapshot.files.map { file ->
            cancel.check()
            val path = root.resolve(file.path).normalize()
            val safe = allowed(file.path) && path.startsWith(root.normalize()) &&
                generateSequence(path) { it.parent }.takeWhile { it.startsWith(root.normalize()) }.none(Files::isSymbolicLink)
            val content = if (safe && Files.isRegularFile(path) && Files.size(path) <= 2_000_000)
                runCatching { Files.readString(path) }.getOrNull()?.takeUnless { '\u0000' in it } else null
            objectOf("path" to file.path, "content" to content, "note" to if (content == null) "Missing, binary, excluded, or over 2 MB; do not infer its contents." else "Current local file; may differ from published PR.")
        }
        val context = json.toJson(objectOf("pr" to snapshot.pr, "allChangedFiles" to snapshot.files,
            "publishedSources" to published, "localHead" to git("rev-parse", "HEAD").checked("Read local revision").trim(),
            "localChangedSources" to local, "repositorySourceIndex" to index,
            "publishedConversations" to snapshot.threads))
        require(context.length <= 2_500_000) { "This PR exceeds the supported feedback context size. No truncated assessment was generated." }
        return context
    }
}
