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

/** Short `file:line` location for the Drafts list; the full path is the row tooltip. */
internal fun draftLocation(draft: ReviewDraft, snapshot: ReviewSnapshot?): String {
    val anchor = draft.anchor
    val thread = snapshot?.threads?.firstOrNull { it.id == draft.threadId }
    return when {
        anchor != null -> anchor.path.substringAfterLast('/') + ":" +
            (if (anchor.startLine == anchor.endLine) "${anchor.endLine}" else "${anchor.startLine}–${anchor.endLine}") +
            if (anchor.side == DiffSide.LEFT) " · base" else ""
        thread != null -> "${thread.path.substringAfterLast('/')}${thread.line?.let { ":$it" }.orEmpty()}"
        draft.kind == DraftKind.REVIEW -> "Review summary"
        else -> "Discussion"
    }
}

internal fun draftListDetails(draft: ReviewDraft, snapshot: ReviewSnapshot?): String = listOfNotNull(
    "AI draft".takeIf { draft.aiGenerated },
    when (draft.kind) { DraftKind.REPLY -> "Reply"; DraftKind.GENERAL -> "PR discussion"; else -> null },
    draftLocation(draft, snapshot),
).joinToString(" · ")

internal fun draftStatuses(draft: ReviewDraft): List<String> = listOfNotNull(when (draft.state) {
    DraftState.NEEDS_RECHECK -> "Needs recheck".takeUnless { draft.addressed }
    DraftState.FAILED -> "Publish failed"
    DraftState.PUBLISHING -> "Publishing"
    else -> null
}, "Looks addressed".takeIf { draft.addressed })

internal class DraftQueuePanel(
    private val navigate: (ReviewDraft) -> Unit,
    private val edit: (ReviewDraft) -> Unit = navigate,
    private val delete: ((ReviewDraft) -> Unit)? = null,
    private val include: (ReviewDraft, Boolean) -> Unit,
) : JPanel(BorderLayout()) {
    private val model = DefaultListModel<ReviewDraft>()
    private val list = object : JBList<ReviewDraft>(model) {
        override fun getToolTipText(event: MouseEvent): String? {
            val index = locationToIndex(event.point)
            if (index < 0) return null
            val bounds = getCellBounds(index, index)
            if (!bounds.contains(event.point)) return null
            val draft = model.getElementAt(index)
            return if (event.x - bounds.x < checkboxWidth) inclusionTooltip(draft) else fullLocation(draft)
        }
    }
    private var snapshot: ReviewSnapshot? = null
    private val summary = com.intellij.ui.components.JBLabel().apply {
        componentStyle = com.intellij.util.ui.UIUtil.ComponentStyle.SMALL; fontColor = com.intellij.util.ui.UIUtil.FontColor.BRIGHTER
    }
    private val selectAll = ActionLink("Select all").apply {
        autoHideOnDisable = false
        addActionListener {
            val eligible = this@DraftQueuePanel.model.elements().toList().filter(::canInclude)
            val all = eligible.all { it.id in included }
            eligible.filter { (it.id in included) == all }.forEach { include(it, !all) }
        }
    }
    private val header = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(6, 12, 2, 12)
        add(summary); add(selectAll, BorderLayout.EAST)
    }
    private var included = emptySet<String>()
    private var busy = false
    private val checkboxWidth get() = JBUI.scale(26)
    private fun canInclude(draft: ReviewDraft) = !busy && draft.state !in
        setOf(DraftState.PUBLISHING, DraftState.NEEDS_RECHECK, DraftState.PUBLISHED) && draft.kind != DraftKind.REVIEW
    private fun inclusionTooltip(draft: ReviewDraft): String = when {
        busy -> "Wait for the current operation to finish"
        draft.addressed && draft.state == DraftState.NEEDS_RECHECK -> "The last AI review found this addressed. Delete it, or recheck its location to include it"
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
    private fun fullLocation(draft: ReviewDraft): String? = draft.anchor?.path
        ?: snapshot?.threads?.firstOrNull { it.id == draft.threadId }?.path
    private fun showMenu(event: MouseEvent) {
        val index = list.locationToIndex(event.point)
        if (index < 0 || !list.getCellBounds(index, index).contains(event.point)) return
        list.selectedIndex = index
        val draft = model.getElementAt(index)
        val group = com.intellij.openapi.actionSystem.DefaultActionGroup()
        fun item(text: String, icon: Icon?, enabled: Boolean, run: () -> Unit) = group.add(object : com.intellij.openapi.project.DumbAwareAction(text, null, icon) {
            override fun getActionUpdateThread() = com.intellij.openapi.actionSystem.ActionUpdateThread.EDT
            override fun update(e: com.intellij.openapi.actionSystem.AnActionEvent) { e.presentation.isEnabled = enabled }
            override fun actionPerformed(e: com.intellij.openapi.actionSystem.AnActionEvent) = run()
        })
        item("Open", com.intellij.icons.AllIcons.Actions.Preview, !busy) { open(draft) }
        val editable = !busy && draft.kind == DraftKind.INLINE && draft.state !in setOf(DraftState.PUBLISHING, DraftState.NEEDS_RECHECK)
        item("Edit", com.intellij.icons.AllIcons.Actions.Edit, editable) { edit(draft) }
        group.addSeparator()
        item(if (draft.id in included) "Exclude from review" else "Include in review", null, canInclude(draft)) { toggle(draft) }
        delete?.let { remove ->
            group.addSeparator()
            item("Delete", com.intellij.icons.AllIcons.General.Remove, !busy && draft.state != DraftState.PUBLISHING) {
                showCommentConfirmation(list, "Delete draft", "This removes the unpublished comment from your local drafts.", "Delete") { remove(draft) }
            }
        }
        com.intellij.openapi.actionSystem.ActionManager.getInstance()
            .createActionPopupMenu("ProStackedDrafts", group).component.show(list, event.x, event.y)
    }
    init {
        ToolTipManager.sharedInstance().registerComponent(list)
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.fixedCellWidth = 0
        list.setExpandableItemsEnabled(false)
        list.emptyText.text = "No private drafts for this pull request"
        list.accessibleContext.accessibleName = "Drafts; Enter opens the selected draft, Space toggles inclusion in review"
        list.cellRenderer = ListCellRenderer { l, draft, _, selected, _ ->
            val details = draftListDetails(draft, snapshot)
            JPanel(BorderLayout()).apply {
                background = l.background
                val label = "$details · ${reviewExcerpt(draft.body)}"
                add(JBCheckBox().apply {
                    isOpaque = false
                    isSelected = draft.id in included
                    isEnabled = canInclude(draft)
                    preferredSize = java.awt.Dimension(checkboxWidth, preferredSize.height)
                    toolTipText = inclusionTooltip(draft)
                    accessibleContext.accessibleName = "${inclusionTooltip(draft)}: $label"
                }, BorderLayout.WEST)
                add(CommentListRow().apply {
                    update(l, draft.body, details, selected, draftStatuses(draft),
                        accent = if (draft.aiGenerated) ReviewCommentCard.AI_ACCENT else ReviewCommentCard.HUMAN_DRAFT_ACCENT,
                        avatar = if (draft.aiGenerated) ProStackedIcons.ReviewAi else githubAvatar(draft.account, authorAvatar(draft.account), l))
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
            override fun mousePressed(e: MouseEvent) { if (e.isPopupTrigger) showMenu(e) }
            override fun mouseReleased(e: MouseEvent) { if (e.isPopupTrigger) showMenu(e) }
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (!SwingUtilities.isLeftMouseButton(e) || e.clickCount != 1 || index < 0 ||
                    !list.getCellBounds(index, index).contains(e.point)) return
                val draft = model.getElementAt(index)
                if (e.x - list.getCellBounds(index, index).x < checkboxWidth) toggle(draft) else open(draft)
            }
        })
        add(header, BorderLayout.NORTH)
        add(JBScrollPane(list).apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        })
    }
    /** Resolves a login to its GitHub avatar URL when one is known. */
    var authorAvatar: (String) -> String? = { null }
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
        val eligible = drafts.filter(::canInclude)
        val count = eligible.count { it.id in included }
        header.isVisible = drafts.any { it.kind != DraftKind.REVIEW }
        summary.text = "$count of ${eligible.size} included in review"
        selectAll.text = if (eligible.isNotEmpty() && count == eligible.size) "Select none" else "Select all"
        selectAll.isEnabled = eligible.isNotEmpty()
        list.repaint()
    }
}
