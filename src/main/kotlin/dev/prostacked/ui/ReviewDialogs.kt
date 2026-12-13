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
        return JPanel(BorderLayout(0, com.intellij.util.ui.JBUI.scale(10))).apply {
            border = com.intellij.util.ui.JBUI.Borders.empty(8)
            preferredSize = com.intellij.util.ui.JBUI.size(580, 420)
            add(prose("Autosaved privately. Choose drafts in Submit review."), BorderLayout.NORTH)
            add(tabs)
        }
    }
    override fun createActions(): Array<Action> = arrayOf(okAction)
    override fun dispose() { autosave.stop(); save(); super.dispose() }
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
            assessment.text = state.assessments[thread.id]?.let { "AI assessment · ${it.verdict}\n${it.explanation}\n\nEvidence: ${it.evidence.joinToString()}" }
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
        return JPanel(BorderLayout(0, com.intellij.util.ui.JBUI.scale(10))).apply {
            border = com.intellij.util.ui.JBUI.Borders.empty(8)
            preferredSize = com.intellij.util.ui.JBUI.size(580, 520)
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
internal fun reanchor(service: WorkspaceService, draft: ReviewDraft) {
    if (draft.kind != DraftKind.INLINE) return
    val snapshot = service.state.snapshot ?: return
    val files = JComboBox(snapshot.files.toTypedArray())
    files.selectedItem = snapshot.files.firstOrNull { it.path == draft.anchor?.path }
    val side = JComboBox(DiffSide.entries.toTypedArray()).apply { selectedItem = draft.anchor?.side }
    val start = JSpinner(SpinnerNumberModel(draft.anchor?.startLine ?: 1, 1, Int.MAX_VALUE, 1))
    val end = JSpinner(SpinnerNumberModel(draft.anchor?.endLine ?: 1, 1, Int.MAX_VALUE, 1))
    val panel = JPanel(com.intellij.ui.components.panels.VerticalLayout(com.intellij.util.ui.JBUI.scale(12))).apply {
        preferredSize = com.intellij.util.ui.JBUI.size(560, 320)
        add(dialogParagraph("Choose the changed file and line range for this draft."))
        add(JBScrollPane(prose(draft.body)).apply { preferredSize = com.intellij.util.ui.JBUI.size(540, 120) })
        add(dialogField("Changed file", files))
        add(row(dialogField("Diff side", side), dialogField("Start line", start), dialogField("End line", end)))
    }
    if (FormDialog(service.project, "Recheck comment location", panel, "Save location").showAndGet()) {
        runCatching {
            val file = files.selectedItem as ChangedFile
            val anchor = LineAnchor(snapshot.pr.headSha, file.path, side.selectedItem as DiffSide, start.value as Int, end.value as Int)
            DiffAnchors.validate(anchor, file); service.save(draft.copy(anchor = anchor, state = DraftState.DRAFT, error = null))
        }.onFailure { service.message(it.message.orEmpty()) }
    }
}
