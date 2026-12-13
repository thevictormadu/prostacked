package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

data class CachedWorkspace(val owner: String, val name: String, val remote: String, val account: String,
                           val pulls: List<PullRequest>, val stacks: List<PrStack>)
class WorkspaceCache(private val directory: Path) {
    private fun path(root: Path) = directory.resolve(MessageDigest.getInstance("SHA-256").digest(root.toString().toByteArray()).joinToString("") { "%02x".format(it) } + ".json")
    @Synchronized fun read(root: Path): CachedWorkspace? = path(root).let { if (Files.exists(it)) json.fromJson(Files.readString(it), CachedWorkspace::class.java) else null }
    @Synchronized fun write(repo: Repository, account: String, pulls: List<PullRequest>, stacks: List<PrStack>) {
        Files.createDirectories(directory)
        val temporary = Files.createTempFile(directory, "workspace-", ".tmp")
        Files.writeString(temporary, json.toJson(CachedWorkspace(repo.owner, repo.name, repo.remote, account, pulls, stacks)))
        try { Files.move(temporary, path(repo.root), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
        catch (_: java.nio.file.AtomicMoveNotSupportedException) { Files.move(temporary, path(repo.root), StandardCopyOption.REPLACE_EXISTING) }
    }
    fun mergeStacks(remote: List<PrStack>, local: List<PrStack>): List<PrStack> {
        val matched = mutableSetOf<PrStack>()
        fun sameLayout(a: PrStack, b: PrStack) = a.base == b.base && a.layers.map { it.branch } == b.layers.map { it.branch }
        return remote.map { stack ->
            val candidate = local.firstOrNull { it.locallyModified && sameLayout(it, stack) }
                ?: local.firstOrNull { it.number == stack.number && stack.number != null }
            if (candidate != null) matched.add(candidate)
            if (candidate?.locallyModified == true && !sameLayout(candidate, stack)) candidate
            else {
                val pending = candidate?.layers.orEmpty().filter { it.pr == null && stack.layers.none { remoteLayer -> remoteLayer.branch == it.branch } }
                stack.copy(layers = stack.layers + pending)
            }
        } + local.filter { candidate ->
            candidate !in matched && (candidate.locallyModified || candidate.number == null &&
                remote.none { r -> r.layers.any { rl -> candidate.layers.any { it.branch == rl.branch } } })
        }
    }
}
