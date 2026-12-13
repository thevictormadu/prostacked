package dev.prostacked.ui

import com.intellij.ui.components.*
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

internal class DraftQueuePanel(private val service: WorkspaceService) : JPanel(BorderLayout()) {
    private val model = DefaultListModel<ReviewDraft>()
    private val list = JBList(model)
    private var rendering = false
    private val include = JBCheckBox("Include in review").apply {
        addActionListener {
            val draft = list.selectedValue ?: return@addActionListener
            val snapshot = service.state.snapshot ?: return@addActionListener
            val rows = this@DraftQueuePanel.model.elements().toList()
            service.progress.update(service.session()) { previous ->
                val choice = previous.choice(rows, snapshot.pr.headSha)
                val ids = if (isSelected) choice.ids + draft.id else choice.ids - draft.id
                previous.remember(choice.copy(ids = ids), rows, snapshot.pr.headSha)
            }
        }
    }
    private val open = button("Go to draft") { list.selectedValue?.let(service::navigateDraft) }
    private val edit = button("Edit…") { list.selectedValue?.let { ComposeDialog(service, it).show() } }
    private val discard = button("Discard…") {
        list.selectedValue?.let { draft ->
            if (confirm(service.project, "Discard private draft", draft.body, "Discard") && service.drafts().any { it.id == draft.id && it.body == draft.body && it.anchor == draft.anchor && it.state !in setOf(DraftState.PUBLISHING, DraftState.PUBLISHED) }) service.remove(draft)
        }
    }
    init {
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION
        list.emptyText.text = "No private drafts for this pull request"
        list.accessibleContext.accessibleName = "Private drafts for this pull request"
        list.cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(l: JList<*>?, value: Any?, index: Int, selected: Boolean, focus: Boolean): java.awt.Component {
                val d = value as ReviewDraft
                val anchor = d.anchor
                val thread = service.state.snapshot?.threads?.firstOrNull { it.id == d.threadId }
                val location = when {
                    anchor != null -> "${anchor.path}:${anchor.startLine}–${anchor.endLine} (${anchor.side.name.lowercase()})"
                    thread != null -> "${thread.path}${thread.line?.let { ":$it" }.orEmpty()}"
                    d.kind == DraftKind.REVIEW -> "Review summary"
                    else -> "Discussion"
                }
                return super.getListCellRendererComponent(l, "${draftDescription(d)} · $location · ${reviewExcerpt(d.body)}", index, selected, focus)
            }
        }
        list.addListSelectionListener {
            if (!rendering && !it.valueIsAdjusting && service.state.snapshot != null) {
                service.progress.update(service.session()) { p -> p.copy(draftId = list.selectedValue?.id) }
                updateActions()
            }
        }
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openDraft")
        list.actionMap.put("openDraft", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { open.doClick() }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && index >= 0 &&
                    list.getCellBounds(index, index).contains(e.point)) open.doClick()
            }
        })
        add(row(ActionLink("Changed files") { service.change { it.copy(showDrafts = false) } }, JBLabel("Private drafts")), BorderLayout.NORTH)
        add(JBScrollPane(list))
        add(column(row(include), row(open, edit, discard)), BorderLayout.SOUTH)
    }
    fun update(snapshot: ReviewSnapshot) {
        val drafts = service.drafts().filter { it.state != DraftState.PUBLISHED }
            .map { if (needsReviewRecheck(it, snapshot)) it.copy(state = DraftState.NEEDS_RECHECK) else it }
            .sortedBy { it.createdAt }
        val selected = service.progress.get(service.session()).draftId
        rendering = true
        try {
            if (model.elements().toList() != drafts) { model.clear(); drafts.forEach(model::addElement) }
            list.selectedIndex = drafts.indexOfFirst { it.id == selected }.takeIf { it >= 0 } ?: if (drafts.isEmpty()) -1 else 0
        } finally { rendering = false }
        updateActions()
    }
    private fun updateActions() {
        val draft = list.selectedValue
        val editable = draft != null && !service.state.busy && draft.state != DraftState.PUBLISHING
        include.isEnabled = editable && draft.state != DraftState.NEEDS_RECHECK && draft.kind != DraftKind.REVIEW
        include.isSelected = draft != null && draft.id in service.progress.get(service.session())
            .choice(model.elements().toList(), service.state.snapshot!!.pr.headSha).ids
        open.isEnabled = draft != null && !service.state.busy
        edit.isEnabled = editable && draft.state in setOf(DraftState.DRAFT, DraftState.READY, DraftState.NEEDS_RECHECK)
        discard.isEnabled = editable
    }
}
