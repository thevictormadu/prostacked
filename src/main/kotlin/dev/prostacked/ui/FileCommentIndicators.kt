package dev.prostacked.ui

import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon

internal data class FileCommentIndicators(val drafts: Int = 0, val aiDrafts: Int = 0, val published: Int = 0) {
    val humanDrafts get() = (drafts - aiDrafts).coerceAtLeast(0)
    val humanDraftDescription get() = "$humanDrafts unpublished manual ${if (humanDrafts == 1) "draft" else "drafts"}"
    val aiDraftDescription get() = "$aiDrafts unpublished AI-generated ${if (aiDrafts == 1) "draft" else "drafts"}"
    val draftDescription get() = "$drafts unpublished ${if (drafts == 1) "comment" else "comments"}" +
        if (aiDrafts > 0) " · $aiDrafts AI-generated" else ""
    val publishedDescription get() = "$published published ${if (published == 1) "comment" else "comments"}"
}

/** File-level counts include replies and resolved/outdated discussions on files still in this PR. */
internal fun fileCommentIndicators(snapshot: ReviewSnapshot, drafts: List<ReviewDraft>): Map<String, FileCommentIndicators> {
    val paths = snapshot.files.map { it.path }.toSet()
    val result = mutableMapOf<String, FileCommentIndicators>()
    fun add(path: String?, update: (FileCommentIndicators) -> FileCommentIndicators) {
        if (path != null && path in paths) result[path] = update(result[path] ?: FileCommentIndicators())
    }
    snapshot.threads.groupBy { it.path }.forEach { (path, threads) ->
        val count = threads.flatMap { it.comments }.distinctBy { it.id }.size
        if (count > 0) add(path) { it.copy(published = count) }
    }
    drafts.filter { it.pr == snapshot.pr.number }.distinctBy { it.id }.forEach { draft ->
        val path = when (draft.kind) {
            DraftKind.INLINE -> draft.anchor?.path
            DraftKind.REPLY -> snapshot.threads.firstOrNull { it.id == draft.threadId }?.path ?: draft.anchor?.path
            else -> null
        }
        if (draft.state == DraftState.PUBLISHED) {
            // Keep the count steady while GitHub catches up after publication, without double-counting.
            if (needsLocalReviewCard(draft, snapshot)) add(path) { it.copy(published = it.published + 1) }
        } else add(path) { it.copy(drafts = it.drafts + 1, aiDrafts = it.aiDrafts + if (draft.aiGenerated) 1 else 0) }
    }
    return result
}

internal object DraftCommentIcons {
    val amber = ReviewCommentCard.HUMAN_DRAFT_ACCENT
    val human: Icon = dot(false)
    val ai: Icon = dot(true)
    private fun dot(ai: Boolean) = object : Icon {
        override fun getIconWidth() = JBUI.scale(12)
        override fun getIconHeight() = JBUI.scale(12)
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val graphics = g.create() as Graphics2D
            try {
                graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val outer = JBUI.scale(1)
                graphics.color = if (ai) ReviewCommentCard.AI_ACCENT else amber
                graphics.fillOval(x + outer, y + outer, iconWidth - outer * 2, iconHeight - outer * 2)

            } finally { graphics.dispose() }
        }
    }
}
