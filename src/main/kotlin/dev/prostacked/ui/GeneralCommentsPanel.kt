package dev.prostacked.ui

import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.*

/** Keep composers mounted across workspace updates so in-progress text is never replaced. */
internal class GeneralCommentsPanel(private val service: WorkspaceService, private val key: ReviewTabKey) : JPanel(BorderLayout(0, JBUI.scale(12))) {
    private val cards = linkedMapOf<String, InlineCommentCard>()
    private val content = JPanel(VerticalLayout(JBUI.scale(12))).apply { isOpaque = false }
    private var freshId: String? = null
    private val addComment = commentCardButton("Add comment").apply {
        toolTipText = "Write a general comment on this pull request. It stays unpublished until you publish it."
        addActionListener {
            if (active() && !service.state.busy && freshId == null) startComment().focusEditor()
        }
    }
    init {
        isOpaque = false
        add(content)
        add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            add(addComment)
        }, BorderLayout.NORTH)
    }
    private fun active() = service.state.snapshotFor(key) != null
    private fun removeCard(id: String) { cards.remove(id)?.let(content::remove); if (freshId == id) freshId = null; revalidate(); repaint() }
    private fun mount(draft: ReviewDraft, fresh: Boolean): InlineCommentCard {
        val card = InlineCommentCard(draft, { null }, fresh,
            save = { value -> check(active()); freshId = null; service.save(value) },
            remove = { value -> check(active()); service.remove(value) },
            publish = { value ->
                check(active())
                if (service.demo) "Demo mode: the comment remains unpublished."
                else { service.publishSingleComment(value.id); null }
            }, cancelNew = { removeCard(draft.id); update(service.state) },
            editorBackground = { background })
        cards[draft.id] = card
        content.add(card)
        card.resized = { content.revalidate(); revalidate(); repaint() }
        revalidate(); repaint()
        return card
    }
    private fun startComment(): InlineCommentCard {
        val draft = service.newDraft(DraftKind.GENERAL, "")
        freshId = draft.id
        return mount(draft, true).also { update(service.state) }
    }
    /** Continues the comment being written, so one reply can quote several people. */
    fun quote(markdown: String) {
        if (!active()) return
        val card = freshId?.let(cards::get) ?: cards.values.lastOrNull { it.isEditing } ?: startComment()
        card.quote(markdown)
    }
    fun focusDraft(id: String) { cards[id]?.focusCard() }
    fun update(state: WorkspaceState) {
        val current = state.snapshotFor(key) != null
        val editable = current && !state.busy
        addComment.isEnabled = editable && freshId == null
        if (!current) {
            cards.values.forEach { it.update(it.draft, false, false) }
            return
        }
        val drafts = service.drafts().filter { it.kind == DraftKind.GENERAL && needsLocalReviewCard(it, requireNotNull(state.snapshotFor(key))) }
        val ids = drafts.map { it.id }.toSet()
        cards.keys.filter { it !in ids && it != freshId }.toList().forEach(::removeCard)
        drafts.forEach { draft ->
            val card = cards[draft.id] ?: mount(draft, false)
            card.update(draft, editable && draft.state !in setOf(DraftState.PUBLISHING, DraftState.PUBLISHED), editable && !state.offline)
        }
        freshId?.let(cards::get)?.let { it.update(it.draft, editable, editable && !state.offline) }
        revalidate(); repaint()
    }
}
