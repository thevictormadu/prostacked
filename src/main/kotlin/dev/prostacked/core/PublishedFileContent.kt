package dev.prostacked.core

/** Read immutable Git objects, never a file from the active worktree. */
internal fun publishedLocalContent(root: java.nio.file.Path, runner: ProcessRunner, path: String, sha: String): String? {
    if (!sha.matches(Regex("[0-9a-fA-F]{40,64}"))) return null
    val objectName = "$sha:$path"
    val size = runner.run(root, listOf("git", "cat-file", "-s", objectName))
    if (size.code != 0 || size.stdout.trim().toLongOrNull()?.let { it in 0..5_000_000 } != true) return null
    val result = runner.run(root, listOf("git", "show", "--no-ext-diff", "--no-textconv", objectName))
    if (result.code != 0 || '\u0000' in result.stdout) return null
    return result.stdout
}
