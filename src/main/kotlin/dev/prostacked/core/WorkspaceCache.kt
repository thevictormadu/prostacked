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
    fun mergeStacks(remote: List<PrStack>, local: List<PrStack>): List<PrStack> = remote.map { stack ->
        val pending = local.firstOrNull { it.number == stack.number && stack.number != null }?.layers.orEmpty()
            .filter { it.pr == null && stack.layers.none { remoteLayer -> remoteLayer.branch == it.branch } }
        stack.copy(layers = stack.layers + pending)
    } + local.filter { candidate ->
        candidate.number == null && remote.none { r -> r.layers.any { rl -> candidate.layers.any { it.branch == rl.branch } } }
    }
}
