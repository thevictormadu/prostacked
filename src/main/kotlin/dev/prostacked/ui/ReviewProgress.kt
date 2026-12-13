package dev.prostacked.ui

import dev.prostacked.core.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class ReviewSession(val root: String, val repository: String, val account: String, val number: Int) {
    val storageKey: String get() = digest(json.toJson(this))
}
internal data class DraftSelection(val version: String, val included: Boolean)
internal data class ReviewProgress(
    val file: String? = null,
    val draftId: String? = null,
    val head: String = "",
    val summary: String = "",
    val event: String = "COMMENT",
    val selection: Map<String, DraftSelection> = emptyMap(),
) {
    fun choice(drafts: List<ReviewDraft>, revision: String): ReviewSubmissionChoice {
        val included = drafts.filter { draft ->
            val saved = selection[draft.id]
            draft.state !in setOf(DraftState.NEEDS_RECHECK, DraftState.PUBLISHED) && when {
                saved == null -> reviewIncludedByDefault(draft)
                saved.version != draftVersion(draft) || head != revision -> false
                else -> saved.included
            }
        }
        return ReviewSubmissionChoice(included.map { it.id }.toSet(), summary, if (head == revision) event else "COMMENT")
    }

    fun remember(choice: ReviewSubmissionChoice, drafts: List<ReviewDraft>, revision: String) = copy(
        summary = choice.summary, event = choice.event, head = revision,
        selection = drafts.associate { it.id to DraftSelection(draftVersion(it), it.id in choice.ids) })
}

private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
private fun draftVersion(draft: ReviewDraft) = digest(json.toJson(listOf(draft.body, draft.anchor, draft.threadId, draft.replyTo)))

/** Private, per-working-copy navigation and submission choices. Publication receipts stay in ReviewStore. */
internal class ReviewProgressStore(private val directory: Path) {
    companion object { private val updateLock = Any() }
    private fun path(key: ReviewSession) = directory.resolve(key.storageKey + ".json")
    fun get(key: ReviewSession): ReviewProgress {
        val file = path(key)
        return if (Files.isRegularFile(file)) json.fromJson(Files.readString(file), ReviewProgress::class.java) else ReviewProgress()
    }
    fun update(key: ReviewSession, transform: (ReviewProgress) -> ReviewProgress) {
        synchronized(updateLock) {
            Files.createDirectories(directory)
            java.nio.channels.FileChannel.open(directory.resolve(key.storageKey + ".lock"),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE).use { channel ->
                channel.lock().use { write(key, transform) }
            }
        }
    }
    private fun write(key: ReviewSession, transform: (ReviewProgress) -> ReviewProgress) {
        val old = get(key)
        val next = transform(old)
        if (old == next) return
        val temp = Files.createTempFile(directory, "review-", ".tmp")
        try {
            Files.writeString(temp, json.toJson(next))
            try { Files.move(temp, path(key), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: java.nio.file.AtomicMoveNotSupportedException) { Files.move(temp, path(key), StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
    }
}
