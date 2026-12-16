package dev.prostacked.ui

import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

internal fun currentDrafts(snapshot: ReviewSnapshot, drafts: List<ReviewDraft>) = drafts
    .filter { it.pr == snapshot.pr.number && it.state != DraftState.PUBLISHED }
    .map { if (needsReviewRecheck(it, snapshot)) it.copy(state = DraftState.NEEDS_RECHECK) else it }
    .sortedBy { it.createdAt }

internal class DraftQueuePanel(
    private val navigate: (ReviewDraft) -> Unit,
    private val include: (ReviewDraft, Boolean) -> Unit,
) : JPanel(BorderLayout()) {
    private val model = DefaultListModel<ReviewDraft>()
    private val list = object : JBList<ReviewDraft>(model) {
        override fun getToolTipText(event: MouseEvent): String? {
            val index = locationToIndex(event.point)
            if (index < 0) return null
            val bounds = getCellBounds(index, index)
            if (!bounds.contains(event.point) || event.x - bounds.x >= checkboxWidth) return null
            return inclusionTooltip(model.getElementAt(index))
        }
    }
    private var snapshot: ReviewSnapshot? = null
    private var included = emptySet<String>()
    private var busy = false
    private val checkboxWidth get() = JBUI.scale(26)
    private fun canInclude(draft: ReviewDraft) = !busy && draft.state !in
        setOf(DraftState.PUBLISHING, DraftState.NEEDS_RECHECK, DraftState.PUBLISHED) && draft.kind != DraftKind.REVIEW
    private fun inclusionTooltip(draft: ReviewDraft): String = when {
        busy -> "Wait for the current operation to finish"
        draft.state == DraftState.NEEDS_RECHECK -> "Recheck this draft’s location before including it in review"
        draft.state == DraftState.PUBLISHING -> "This draft is being published"
        draft.kind == DraftKind.REVIEW -> "Edit the review summary in Submit review"
        draft.id in included -> "Exclude draft from review"
        else -> "Include draft in review"
    }
    private fun toggle(draft: ReviewDraft) {
        if (canInclude(draft)) include(draft, draft.id !in included)
    }
    private fun open(draft: ReviewDraft) { if (!busy) navigate(draft) }
    init {
        ToolTipManager.sharedInstance().registerComponent(list)
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.fixedCellWidth = 0
        list.setExpandableItemsEnabled(false)
        list.emptyText.text = "No private drafts for this pull request"
        list.accessibleContext.accessibleName = "Drafts; Enter opens the selected draft, Space toggles inclusion in review"
        list.cellRenderer = ListCellRenderer { l, draft, _, selected, _ ->
            val anchor = draft.anchor
            val thread = snapshot?.threads?.firstOrNull { it.id == draft.threadId }
            val location = when {
                anchor != null -> "${anchor.path}:${anchor.startLine}–${anchor.endLine} (${anchor.side.name.lowercase()})"
                thread != null -> "${thread.path}${thread.line?.let { ":$it" }.orEmpty()}"
                draft.kind == DraftKind.REVIEW -> "Review summary"
                else -> "Discussion"
            }
            JPanel(BorderLayout()).apply {
                background = l.background
                val label = "${draftDescription(draft)} · $location · ${reviewExcerpt(draft.body)}"
                add(JBCheckBox().apply {
                    isOpaque = false
                    isSelected = draft.id in included
                    isEnabled = canInclude(draft)
                    preferredSize = java.awt.Dimension(checkboxWidth, preferredSize.height)
                    toolTipText = inclusionTooltip(draft)
                    accessibleContext.accessibleName = "${inclusionTooltip(draft)}: $label"
                }, BorderLayout.WEST)
                add(CommentListRow().apply {
                    update(l, draft.body, "${draftDescription(draft)} · $location", selected,
                        accent = if (draft.aiGenerated) ReviewCommentCard.AI_ACCENT else ReviewCommentCard.HUMAN_DRAFT_ACCENT)
                })
            }
        }
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openDraft")
        list.actionMap.put("openDraft", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { list.selectedValue?.let(::open) }
        })
        list.inputMap.put(KeyStroke.getKeyStroke("SPACE"), "includeDraft")
        list.actionMap.put("includeDraft", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { list.selectedValue?.let(::toggle) }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (!SwingUtilities.isLeftMouseButton(e) || e.clickCount != 1 || index < 0 ||
                    !list.getCellBounds(index, index).contains(e.point)) return
                val draft = model.getElementAt(index)
                if (e.x - list.getCellBounds(index, index).x < checkboxWidth) toggle(draft) else open(draft)
            }
        })
        add(JBScrollPane(list).apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        })
    }
    fun update(snapshot: ReviewSnapshot, drafts: List<ReviewDraft>, included: Set<String>, busy: Boolean, selectedDraftId: String? = null) {
        this.snapshot = snapshot
        this.included = included
        this.busy = busy
        val selected = list.selectedValue?.id
        if (model.elements().toList() != drafts) {
            model.clear(); drafts.forEach(model::addElement)
            list.selectedIndex = drafts.indexOfFirst { it.id == selected }
        }
        if (selectedDraftId != null) {
            val index = drafts.indexOfFirst { it.id == selectedDraftId }
            if (index >= 0 && list.selectedIndex != index) {
                list.selectedIndex = index
                list.ensureIndexIsVisible(index)
            }
        }
        list.repaint()
    }
}
