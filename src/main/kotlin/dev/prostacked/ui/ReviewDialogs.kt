package dev.prostacked.ui

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.*
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.*
import javax.swing.event.DocumentEvent

internal class ComposeDialog(private val service: WorkspaceService, private var draft: ReviewDraft) : DialogWrapper(service.project) {
    private val text = prose(draft.body, true)
    private val preview = JEditorPane("text/html", "").apply { isEditable = false }
    private val autosave = Timer(450) { save() }.apply { isRepeats = false }
    private var readyOnClose = false
    init {
        title = "Private draft · ${draft.anchor?.let { "${it.path}:${it.startLine}–${it.endLine}" } ?: draft.kind.name.lowercase()}"
        setOKButtonText("Done")
        text.document.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) { autosave.restart(); updatePreview() } })
        updatePreview(); init()
    }
    private fun updatePreview() {
        val html = org.commonmark.renderer.html.HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build()
            .render(org.commonmark.parser.Parser.builder().build().parse(text.text))
        // Do not let Markdown images fetch remote URLs while previewing a private draft.
        preview.text = "<html><body>${html.replace(Regex("<img[^>]*>"), "[image]")}</body></html>"
    }
    private fun save() {
        if (text.text.isBlank() || draft.state == DraftState.PUBLISHED || draft.state == DraftState.PUBLISHING) return
        if (text.text != draft.body) { draft = draft.edit(text.text); service.save(draft) }
        else if (service.drafts().none { it.id == draft.id }) service.save(draft)
    }
    override fun createCenterPanel(): JComponent {
        val tabs = JTabbedPane().apply { addTab("Markdown", JBScrollPane(text)); addTab("Preview", JBScrollPane(preview)) }
        return JPanel(BorderLayout()).apply {
            preferredSize = Dimension(700, 420)
            add(prose("Autosaved privately. Mark ready adds this draft to your publication queue; it does not send it to GitHub."), BorderLayout.NORTH)
            add(tabs)
            add(row(button("Mark ready") {
                save()
                runCatching { draft = draft.ready(); service.save(draft); readyOnClose = true; close(OK_EXIT_CODE) }.onFailure { service.message(it.message.orEmpty()) }
            }), BorderLayout.SOUTH)
        }
    }
    override fun dispose() { autosave.stop(); if (!readyOnClose) save(); super.dispose() }
}
internal class ThreadDialog(private val service: WorkspaceService, private val thread: ReviewThread) : DialogWrapper(service.project) {
    private val assessment = prose("")
    private val commentCards = mutableListOf<PublishedReviewCommentCard>()
    private val openedPr = service.state.snapshot?.pr?.number
    private val openedRepo = service.state.repository
    private val unsubscribe: () -> Unit
    init {
        title = "${thread.path}:${thread.line ?: "outdated"} · ${if (thread.resolved) "Resolved" else "Open"} thread"
        setOKButtonText("Done"); init()
        unsubscribe = service.listen { state ->
            val active = state.repository == openedRepo && state.snapshot?.pr?.number == openedPr
            commentCards.forEach { it.updateActions(emptyList(), active && !state.busy && !state.offline) }
            assessment.text = state.assessments[thread.id]?.let { "AI assessment · ${it.verdict}\n${it.explanation}\n\nEvidence: ${it.evidence.joinToString()}\n\nSuggested reply:\n${it.suggestedReply}" }
                ?: "Analyze this thread to evaluate whether the feedback applies."
        }
    }
    override fun createCenterPanel(): JComponent {
        val body = column(*thread.comments.map { comment ->
            val anchor = thread.line?.let { LineAnchor(service.state.snapshot!!.pr.headSha, thread.path, thread.side, thread.startLine ?: it, it) }
            PublishedReviewCommentCard(comment, anchor, null, hasKnownAiOrigin(comment, service.drafts()), emptyList(),
                { javax.swing.UIManager.getColor("Panel.background") }, service.state.account,
                { current, value, done ->
                    if (service.state.repository == openedRepo && service.state.snapshot?.pr?.number == openedPr)
                        service.changePublishedComment(current, value, done)
                    else done(Result.failure(IllegalStateException("Reopen this PR before changing a comment.")))
                }).also { commentCards.add(it) }
        }.toTypedArray(), assessment)
        return JPanel(BorderLayout()).apply {
            preferredSize = Dimension(760, 520)
            add(JBScrollPane(body))
            add(column(row(button("Reply") { ComposeDialog(service, service.newDraft(DraftKind.REPLY, "", thread = thread)).show() },
                button("Analyze") { service.analyze(listOf(thread)) },
                button("Fix with AI") { close(OK_EXIT_CODE); service.fix(thread) }), row(button(if (thread.resolved) "Reopen thread" else "Resolve thread") {
                    if (confirm(service.project, "Update thread", "${if (thread.resolved) "Reopen" else "Resolve"} this conversation on GitHub?", "Update thread")) {
                        close(OK_EXIT_CODE); service.resolveFeedback(thread)
                    }
                })), BorderLayout.SOUTH)
        }
    }
    override fun dispose() { unsubscribe(); super.dispose() }
}
internal class DraftsDialog(private val service: WorkspaceService, initialDraftId: String? = null) : DialogWrapper(service.project) {
    private val model = DefaultListModel<ReviewDraft>()
    private val list = JBList(model)
    private val preview = prose("")
    private val unsubscribe: () -> Unit
    init {
        title = "Unpublished review comments"; setOKButtonText("Done")
        list.selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        list.cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(l: JList<*>?, value: Any?, i: Int, selected: Boolean, focus: Boolean): java.awt.Component {
                val d = value as ReviewDraft
                return super.getListCellRendererComponent(l, "${d.state} · ${d.anchor?.let { "${it.path}:${it.startLine}–${it.endLine}" } ?: d.kind} · ${d.body.lineSequence().firstOrNull().orEmpty().take(70)}", i, selected, focus)
            }
        }
        list.addListSelectionListener { preview.text = list.selectedValuesList.joinToString("\n\n────────\n\n") { it.body + (it.error?.let { e -> "\n\n$e" } ?: "") } }
        init()
        unsubscribe = service.listen {
            val selected = list.selectedValuesList.map { it.id }.toSet()
            model.clear(); service.drafts().filter { it.state != DraftState.PUBLISHED }.forEach(model::addElement)
            list.selectedIndices = (0 until model.size()).filter { model[it].id in selected }.toIntArray()
        }
        initialDraftId?.let { id ->
            val index = (0 until model.size()).firstOrNull { model[it].id == id }
            if (index != null) { list.selectedIndex = index; list.ensureIndexIsVisible(index) }
        }
    }
    override fun createCenterPanel(): JComponent = JPanel(BorderLayout()).apply {
        preferredSize = Dimension(920, 520)
        add(prose("These comments and AI suggestions are saved locally. Edit them, then mark the ones you want to send ready. Nothing is sent to GitHub until you confirm Publish."), BorderLayout.NORTH)
        add(JSplitPane(JSplitPane.VERTICAL_SPLIT, JBScrollPane(list), JBScrollPane(preview)).apply { resizeWeight = 0.5 })
        add(column(row(button("Edit selected") { list.selectedValue?.let { ComposeDialog(service, it).show() } },
            button("Mark selected ready") { list.selectedValuesList.forEach { d -> runCatching { service.save(d.ready()) }.onFailure { service.message(it.message.orEmpty()) } } },
            button("Re-anchor…") { list.selectedValue?.let(::reanchor) },
            button("Discard selected") {
                val selected = list.selectedValuesList
                if (selected.isNotEmpty() && confirm(service.project, "Discard drafts", "Discard ${selected.size} private drafts?", "Discard")) selected.forEach(service::remove)
            }), row(button("Mark all drafts ready") {
                val pending = service.drafts().filter { it.state == DraftState.DRAFT }
                if (confirm(service.project, "Mark drafts ready", pending.joinToString("\n\n") { it.body }, "Mark ${pending.size} ready")) pending.forEach { service.save(it.ready()) }
            }, button("Publish selected…") { val ids = list.selectedValuesList.map { it.id }.toSet(); close(OK_EXIT_CODE); WorkspaceActions(service).publish(ids) })), BorderLayout.SOUTH)
    }
    private fun reanchor(draft: ReviewDraft) {
        if (draft.kind != DraftKind.INLINE) return
        val snapshot = service.state.snapshot ?: return
        val files = JComboBox(snapshot.files.toTypedArray())
        files.selectedItem = snapshot.files.firstOrNull { it.path == draft.anchor?.path }
        val side = JComboBox(DiffSide.entries.toTypedArray()).apply { selectedItem = draft.anchor?.side }
        val start = JSpinner(SpinnerNumberModel(draft.anchor?.startLine ?: 1, 1, Int.MAX_VALUE, 1))
        val end = JSpinner(SpinnerNumberModel(draft.anchor?.endLine ?: 1, 1, Int.MAX_VALUE, 1))
        if (FormDialog(service.project, "Recheck comment location", column(prose(draft.body), files, row(side, JBLabel("Start"), start, JBLabel("End"), end)), "Save location").showAndGet()) {
            runCatching {
                val file = files.selectedItem as ChangedFile
                val anchor = LineAnchor(snapshot.pr.headSha, file.path, side.selectedItem as DiffSide, start.value as Int, end.value as Int)
                DiffAnchors.validate(anchor, file); service.save(draft.copy(anchor = anchor, state = DraftState.DRAFT, error = null))
            }.onFailure { service.message(it.message.orEmpty()) }
        }
    }
    override fun dispose() { unsubscribe(); super.dispose() }
}
