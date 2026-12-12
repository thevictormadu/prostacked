package dev.prostacked.core

import com.google.gson.reflect.TypeToken
import java.nio.channels.FileChannel
import java.nio.file.*
import java.security.MessageDigest

/** Disk-backed per-account/PR store. File locks and atomic replacement protect multiple IDE windows. */
class ReviewStore(private val directory: Path) {
    private fun key(account: String, repo: String, pr: Int): String = MessageDigest.getInstance("SHA-256")
        .digest("$account:$repo:$pr".toByteArray()).joinToString("") { "%02x".format(it) }
    @Synchronized private fun <T> access(account: String, repo: String, pr: Int, block: (Path, MutableList<ReviewDraft>) -> T): T {
        Files.createDirectories(directory)
        val name = key(account, repo, pr)
        return FileChannel.open(directory.resolve("$name.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                val path = directory.resolve("$name.json")
                val drafts = if (Files.exists(path)) {
                    // Corruption is surfaced, never replaced with an empty store.
                    json.fromJson<MutableList<ReviewDraft>>(Files.readString(path), object : TypeToken<MutableList<ReviewDraft>>() {}.type)
                        ?: error("Draft storage is unreadable: $path")
                } else mutableListOf()
                block(path, drafts)
            }
        }
    }
    private fun write(path: Path, drafts: List<ReviewDraft>) {
        val temp = Files.createTempFile(directory, "drafts-", ".tmp")
        try {
            Files.writeString(temp, json.toJson(drafts))
            FileChannel.open(temp, StandardOpenOption.WRITE).use { it.force(true) }
            try { Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
    }
    fun list(account: String, repo: String, pr: Int): List<ReviewDraft> = access(account, repo, pr) { _, items -> items.toList() }
    fun save(draft: ReviewDraft) = access(draft.account, draft.repo, draft.pr) { path, items ->
        val previous = items.firstOrNull { it.id == draft.id }
        check(previous?.state != DraftState.PUBLISHED || draft == previous) { "Published comments cannot be overwritten locally." }
        items.removeAll { it.id == draft.id }; items.add(draft); write(path, items)
    }
    fun remove(draft: ReviewDraft) = access(draft.account, draft.repo, draft.pr) { path, items ->
        check(items.none { it.id == draft.id && it.state in setOf(DraftState.PUBLISHED, DraftState.PUBLISHING) }) { "Cannot discard a published or in-flight comment." }
        items.removeAll { it.id == draft.id }; write(path, items)
    }
    /** Only called after GitHub confirms an edit or deletion; retain publication identity on edits. */
    fun reconcilePublishedComment(account: String, repo: String, pr: Int, before: ReviewComment, after: ReviewComment?) = access(account, repo, pr) { path, items ->
        val updated = items.mapNotNull { draft ->
            if (draft.state == DraftState.PUBLISHED && draft.account == before.author && draft.marker in before.body) {
                after?.let { draft.copy(body = editablePublishedBody(it.body)) }
            } else if (after == null && draft.kind == DraftKind.REPLY && draft.replyTo == before.id && draft.state != DraftState.PUBLISHED) {
                draft.copy(state = DraftState.NEEDS_RECHECK, error = "The comment you were replying to was deleted. Review this draft before publishing.")
            } else draft
        }
        if (updated != items) write(path, updated)
    }
    fun invalidate(account: String, repo: String, pr: Int, head: String) = access(account, repo, pr) { path, items ->
        val updated = items.map { d ->
            if (d.anchor != null && d.anchor.commit != head && d.state !in setOf(DraftState.PUBLISHED, DraftState.PUBLISHING))
                d.copy(state = DraftState.NEEDS_RECHECK, error = "The published PR changed. Select the current lines and re-anchor this draft.") else d
        }
        if (items != updated) write(path, updated)
    }
}
