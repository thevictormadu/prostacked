package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path

data class PrWorktree(val path: Path, val branch: String?, val head: String, val unavailable: Boolean = false)

internal fun parseWorktrees(output: String): List<PrWorktree> = output.split("\u0000\u0000").mapNotNull { record ->
    val fields = record.split('\u0000')
    val path = fields.firstOrNull { it.startsWith("worktree ") }?.removePrefix("worktree ") ?: return@mapNotNull null
    PrWorktree(Path.of(path), fields.firstOrNull { it.startsWith("branch refs/heads/") }?.removePrefix("branch refs/heads/"),
        fields.firstOrNull { it.startsWith("HEAD ") }?.removePrefix("HEAD ").orEmpty(), fields.any { it.startsWith("prunable") || it == "bare" })
}

fun GitWorkspace.worktrees(): List<PrWorktree> = parseWorktrees(raw("worktree", "list", "--porcelain", "-z"))
fun prWorktree(worktrees: List<PrWorktree>, pr: PullRequest, repository: String): PrWorktree? = worktrees.firstOrNull {
    !it.unavailable && it.branch == pr.head && (pr.headRepository == repository || it.head == pr.headSha)
}
fun sameWorktreePath(first: Path, second: Path): Boolean = runCatching { Files.isSameFile(first, second) }
    .getOrElse { first.toAbsolutePath().normalize() == second.toAbsolutePath().normalize() }
fun otherPrWorktree(worktrees: List<PrWorktree>, pr: PullRequest, repository: String, root: Path): PrWorktree? =
    prWorktree(worktrees, pr, repository)?.takeUnless { sameWorktreePath(it.path, root) }

fun worktreeLabel(worktrees: List<PrWorktree>, pr: PullRequest, repository: String, root: Path): String? =
    otherPrWorktree(worktrees, pr, repository, root)?.let { "In another worktree" }

/** Creates a separate checkout only on explicit user request. Existing branches are never reset. */
fun GitWorkspace.createPrWorktree(pr: PullRequest, repo: Repository, target: Path, cancel: Cancellation): Path = exclusive {
    require(!Files.exists(target)) { "The destination already exists: $target" }
    check(prWorktree(worktrees(), pr, repo.slug) == null) { "The PR branch is already checked out. Refresh and open its worktree." }
    runner.run(root, listOf("git", "fetch", "--no-tags", repo.remote, "pull/${pr.number}/head"), cancellation = cancel).checked("Fetch PR")
    val revision = git("rev-parse", "FETCH_HEAD")
    check(revision == pr.headSha) { "The PR changed. Refresh before creating its worktree." }
    val existing = pr.head in branches()
    if (existing) check(git("rev-parse", "refs/heads/${pr.head}") == pr.headSha) {
        "Local branch ${pr.head} has different commits. Preserve those commits before creating a worktree for this PR."
    }
    val args = listOf("git", "worktree", "add") + (if (existing) emptyList() else listOf("-b", pr.head)) +
        listOf(target.toAbsolutePath().toString(), if (existing) pr.head else pr.headSha)
    runner.run(root, args, cancellation = cancel).checked("Create PR worktree")
    target
}
