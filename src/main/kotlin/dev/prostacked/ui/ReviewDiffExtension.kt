package dev.prostacked.ui

import com.intellij.collaboration.ui.codereview.editor.insertComponentAfter
import com.intellij.diff.*
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer
import com.intellij.diff.tools.util.base.DiffViewerBase
import com.intellij.diff.tools.util.base.DiffViewerListener
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer
import com.intellij.diff.util.Side
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.editor.*
import com.intellij.openapi.editor.event.*
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.markup.*
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import dev.prostacked.core.*
import javax.swing.*

internal data class DiffReviewContext(val service: WorkspaceService, val file: ChangedFile, val snapshot: ReviewSnapshot,
                                      val current: () -> Boolean, val thread: (ReviewThread) -> Unit) {
    companion object { val KEY = Key.create<DiffReviewContext>("prostacked.review") }
}
class ReviewDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val review = request.getUserData(DiffReviewContext.KEY) ?: return
        val controller = InlineReviewController(viewer, review)
        Disposer.register(viewer, controller)
        if (viewer is DiffViewerBase) viewer.addListener(object : DiffViewerListener() {
            override fun onAfterRediff() = controller.reinstall()
        })
        SwingUtilities.invokeLater { withEditorAccess { controller.reinstall() } }
    }
}

private data class CommentTarget(val anchor: LineAnchor, val code: String)
private class InlineReviewController(private val viewer: FrameDiffTool.DiffViewer, private val review: DiffReviewContext) : Disposable {
    private data class Mount(val panel: InlineCommentCard, var anchor: LineAnchor, var inlay: Inlay<*>? = null,
                             var outline: Pair<EditorEx, RangeHighlighter>? = null)
    private val cards = linkedMapOf<String, Mount>()
    private val unsaved = mutableSetOf<String>()
    private val threads = mutableListOf<Inlay<*>>()
    private val threadPanels = mutableMapOf<String, PublishedReviewThreadCard>()
    private var navigatedRequest: String? = null
    private var shownThreads: List<ReviewThread>? = null
    private var shownAiComments = emptySet<Long>()
    private var shownAiEnabled = true
    private val gutters = mutableMapOf<Editor, Pair<CommentTarget, RangeHighlighter>>()
    private var disposed = false
    private fun editor(side: DiffSide): Editor? = when (viewer) {
        is TwosideTextDiffViewer -> if (side == DiffSide.LEFT) viewer.editor1 else viewer.editor2
        is UnifiedDiffViewer -> viewer.editor
        else -> null
    }
    private val editors = listOfNotNull(editor(DiffSide.LEFT), editor(DiffSide.RIGHT)).distinct()
    private val unsubscribe: () -> Unit
    init {
        editors.forEach(::installMouseActions)
        unsubscribe = review.service.listen { synchronize() }
    }
    private fun active() = !disposed && review.current()
    private fun displayLine(side: DiffSide, line: Int): Int = when (viewer) {
        is UnifiedDiffViewer -> viewer.transferLineToOnesideStrict(if (side == DiffSide.LEFT) Side.LEFT else Side.RIGHT, line - 1)
        else -> line - 1
    }
    private fun attach(anchor: LineAnchor, panel: JComponent): Inlay<*>? {
        val e = editor(anchor.side) as? EditorEx ?: return null
        val line = displayLine(anchor.side, anchor.endLine)
        if (e.isDisposed || line !in 0 until e.document.lineCount) return null
        // Native diffs fold unchanged context. An inlay inside a collapsed region is invisible.
        val offset = e.document.getLineStartOffset(line)
        e.foldingModel.runBatchFoldingOperation {
            e.foldingModel.allFoldRegions.filter { !it.isExpanded && offset >= it.startOffset && offset < it.endOffset }
                .forEach { it.isExpanded = true }
        }
        return e.insertComponentAfter(line, DiffCommentHost(panel), 1)
    }
    private fun clearOutline(mount: Mount) {
        val (e, highlighter) = mount.outline ?: return
        mount.outline = null
        if (!e.isDisposed && highlighter.isValid) e.markupModel.removeHighlighter(highlighter)
    }
    /** Shows which lines a comment covers for as long as it is being written. */
    private fun updateOutline(mount: Mount) {
        if (!mount.panel.isEditing) { clearOutline(mount); return }
        if (mount.outline?.second?.isValid == true) return
        val e = editor(mount.anchor.side) as? EditorEx ?: return
        val first = displayLine(mount.anchor.side, mount.anchor.startLine); val last = displayLine(mount.anchor.side, mount.anchor.endLine)
        if (e.isDisposed || first < 0 || last < first || last >= e.document.lineCount) return
        mount.outline = e to addCommentOutline(e, first, last)
    }
    fun reinstall() {
        if (disposed) return
        cards.values.forEach { it.inlay?.takeIf { inlay -> inlay.isValid }?.let(Disposer::dispose); it.inlay = null; clearOutline(it) }
        threads.forEach { if (it.isValid) Disposer.dispose(it) }; threads.clear(); threadPanels.clear(); shownThreads = null
        gutters.keys.toList().forEach(::clearGutter)
        synchronize()
    }
    private fun synchronize() {
        if (!active()) return
        val service = review.service
        val snapshot = service.state.snapshot ?: return
        val published = snapshot.threads.filter { it.path == review.file.path && !it.outdated && it.line != null }
        val allDrafts = service.drafts()
        val knownAiComments = published.flatMap { it.comments }.filter { hasKnownAiOrigin(it, allDrafts) }.map { it.id }.toSet()
        if (shownThreads != published || shownAiComments != knownAiComments || shownAiEnabled != service.state.aiEnabled) {
            threads.forEach { if (it.isValid) Disposer.dispose(it) }; threads.clear(); threadPanels.clear(); shownThreads = published
            shownAiComments = knownAiComments; shownAiEnabled = service.state.aiEnabled
            published.forEach { thread ->
                val anchor = LineAnchor(snapshot.pr.headSha, thread.path, thread.side, thread.startLine ?: thread.line!!, thread.line!!)
                val body = PublishedReviewThreadCard(thread, anchor, { source(anchor) },
                    thread.comments.map { it.id }.filter { it in knownAiComments }.toSet(),
                    { editor(anchor.side)?.colorsScheme?.defaultBackground ?: com.intellij.ui.JBColor.PanelBackground },
                    reply = {
                        if (active()) createCard(service.newDraft(DraftKind.REPLY, "", thread = thread), anchor, true)
                    }, analyze = { if (active()) service.analyze(listOf(thread)) },
                    fix = { if (active()) service.fix(thread) }, resolve = { if (active()) service.resolveFeedback(thread) },
                    generateReply = { if (active()) service.generateReply(thread) },
                    prOpen = snapshot.pr.state == "open", aiEnabled = service.state.aiEnabled,
                    openTerminal = { service.openFixTerminal(thread.id) }, viewFixSummary = { service.viewFixSummary(thread.id) },
                    openLayer = { if (active()) service.openAssessedLayer(thread.id) },
                    dismiss = { if (active()) service.dismissAssessment(thread.id) }, account = service.state.account,
                    commitSuggestion = if (snapshot.pr.state != "open" || service.demo) null else { comment, original, literal, index ->
                        val pr = snapshot.pr
                        val dialog = SuggestionCommitDialog(service.project, pr, anchor, original, literal)
                        if (active() && dialog.showAndGet() && active()) {
                            val headline = dialog.headline
                            service.guarded("Committing suggestion", SuggestionKey(comment.id, index)) { repo, current, token ->
                                check(current.pr.nodeId == pr.nodeId && current.pr.headSha == pr.headSha) { "Refresh the PR first." }
                                service.github(repo).commitSuggestion(pr, anchor, comment, original, literal, headline, token)
                            }
                        }
                    },
                    changeComment = { comment, body, done ->
                        if (active()) service.changePublishedComment(comment, body, done)
                        else done(Result.failure(IllegalStateException("Reopen this PR before changing a comment.")))
                    })
                threadPanels[thread.id] = body
                val inlay = attach(anchor, body)
                if (inlay != null) {
                    threads.add(inlay)
                    body.resized = { SwingUtilities.invokeLater { if (inlay.isValid) inlay.update() } }
                }
                // Unmappable conversations remain available in the PR Comments tab.

            }
        }
        threadPanels.forEach { (id, panel) ->
            val state = service.state
            panel.update(state.assessments[id], state.busy, state.offline, state.analyzingThread == id,
                state.fixingThread == id || id in state.activeFixThreads, state.feedbackFixStatus[id], service.demo, state.generatingReplyThread == id, state.committingSuggestion,
                service.fixBanner(id))
        }
        val stored = allDrafts.filter { draft ->
            needsLocalReviewCard(draft, snapshot) && when (draft.kind) {
                DraftKind.INLINE -> draft.anchor?.let { it.path == review.file.path && it.commit == snapshot.pr.headSha } == true
                DraftKind.REPLY -> published.any { it.id == draft.threadId }
                else -> false
            }
        }
        val ids = stored.map { it.id }.toSet()
        cards.keys.filter { it !in ids && it !in unsaved }.toList().forEach(::removeCard)
        stored.forEach { draft ->
            val anchor = draft.anchor ?: published.firstOrNull { it.id == draft.threadId }?.let {
                LineAnchor(snapshot.pr.headSha, it.path, it.side, it.startLine ?: it.line!!, it.line!!)
            } ?: return@forEach
            if (cards[draft.id] == null) createCard(draft, anchor, false)
            val mount = cards[draft.id] ?: return@forEach
            if (mount.anchor != anchor) { mount.inlay?.takeIf { it.isValid }?.let(Disposer::dispose); mount.inlay = null; clearOutline(mount); mount.anchor = anchor }
            mount.panel.update(draft, active() && !service.state.busy && draft.state !in setOf(DraftState.PUBLISHING, DraftState.PUBLISHED),
                active() && !service.state.busy && !service.state.offline)
        }
        mountCards()
        navigateToComment()
    }
    private fun navigateToComment() {
        val target = review.service.state.reviewCommentTarget ?: return
        if (target.requestId == navigatedRequest || target.path != review.file.path || target.commit != review.snapshot.pr.headSha) return
        val e = editor(target.side) ?: return
        val line = displayLine(target.side, target.line)
        if (e.isDisposed || line !in 0 until e.document.lineCount) return
        navigatedRequest = target.requestId
        SwingUtilities.invokeLater { withEditorAccess {
            if (active() && !e.isDisposed && review.service.state.reviewCommentTarget == target) {
                val position = LogicalPosition(line, 0)
                e.caretModel.moveToLogicalPosition(position)
                e.scrollingModel.scrollTo(position, ScrollType.CENTER)
                target.draftId?.let { id ->
                    cards[id]?.panel?.draft?.threadId?.let { threadPanels[it]?.revealReplies() }
                    val first = displayLine(target.side, target.startLine)
                    if (first in 0..line) e.selectionModel.setSelection(e.document.getLineStartOffset(first), e.document.getLineEndOffset(line))
                    cards[id]?.panel?.let { if (target.edit) it.startEditing() else it.focusCard() }
                }
            }
        } }
    }
    private fun source(anchor: LineAnchor): String? {
        if (anchor.side != DiffSide.RIGHT) return null
        val e = editor(anchor.side) ?: return null
        val first = displayLine(anchor.side, anchor.startLine); val last = displayLine(anchor.side, anchor.endLine)
        if (first < 0 || last < first || last >= e.document.lineCount) return null
        // Unified selections must still represent contiguous right-side lines, not deleted rows.
        if (viewer is UnifiedDiffViewer && (first..last).any { viewer.transferLineFromOnesideStrict(Side.RIGHT, it) < 0 }) return null
        return e.document.charsSequence.subSequence(e.document.getLineStartOffset(first), e.document.getLineEndOffset(last)).toString()
    }
    private fun createCard(draft: ReviewDraft, anchor: LineAnchor, fresh: Boolean) {
        if (!active()) return
        if (fresh) unsaved.add(draft.id)
        val panel = InlineCommentCard(draft, { source(cards[draft.id]?.anchor ?: anchor) }, fresh,
            save = { value -> check(active()) { "Reopen this PR before saving a comment." }; review.service.save(value); unsaved.remove(value.id) },
            remove = { value -> check(active()); review.service.remove(value) },
            publish = { value ->
                check(active())
                if (review.service.demo) "Demo mode: the comment remains unpublished."
                else { review.service.publishSingleComment(value.id); null }
            }, cancelNew = { removeCard(draft.id) },
            editorBackground = { editor(anchor.side)?.colorsScheme?.defaultBackground ?: com.intellij.ui.JBColor.PanelBackground })
        val mount = Mount(panel, anchor)
        cards[draft.id] = mount
        panel.resized = { SwingUtilities.invokeLater {
            if (!disposed) {
                mount.inlay?.takeIf { it.isValid }?.update()
                panel.draft.threadId?.let { threadPanels[it]?.replyResized() }
                if (cards[draft.id] === mount) withEditorAccess { updateOutline(mount) }
            }
        } }
        mountCards()
        if (fresh) panel.focusEditor()
    }
    private fun removeCard(id: String) {
        unsaved.remove(id)
        cards.remove(id)?.let { mount -> clearOutline(mount); mount.inlay?.takeIf { it.isValid }?.let(Disposer::dispose) }
        mountCards()
    }
    private fun mountCards() {
        if (disposed) return
        threadPanels.forEach { (id, thread) ->
            thread.setDraftReplies(cards.values.map { it.panel }.filter { it.draft.kind == DraftKind.REPLY && it.draft.threadId == id })
        }
        cards.values.forEach { mount ->
            val nested = mount.panel.draft.kind == DraftKind.REPLY && mount.panel.draft.threadId in threadPanels
            mount.panel.setNestedReply(nested)
            if (nested) {
                mount.inlay?.takeIf { it.isValid }?.let(Disposer::dispose)
                mount.inlay = null
            } else if (mount.inlay?.isValid != true) mount.inlay = attach(mount.anchor, mount.panel)
            updateOutline(mount)
        }
    }
    private fun compose(target: CommentTarget, suggestion: Boolean = false) {
        if (!active()) return
        cards.entries.firstOrNull { it.key in unsaved && it.value.anchor == target.anchor }?.value?.let { it.panel.focusEditor(); return }
        val body = if (suggestion) suggestionMarkdown(target.code) else ""
        createCard(review.service.newDraft(DraftKind.INLINE, body, target.anchor), target.anchor, true)
    }
    private fun target(e: Editor, hoverLine: Int): CommentTarget? {
        if (!active() || e.isDisposed || e.caretModel.caretCount > 1) return null
        val selection = e.selectionModel
        val range = if (selection.hasSelection()) selectedLineRange(selection.selectionStart, selection.selectionEnd, e.document::getLineNumber)
            else hoverLine..hoverLine
        if (range.first < 0 || range.last >= e.document.lineCount) return null
        var side = if (viewer is TwosideTextDiffViewer && e == viewer.editor1) DiffSide.LEFT else DiffSide.RIGHT
        var start = range.first + 1; var end = range.last + 1
        if (viewer is UnifiedDiffViewer) {
            val first = unifiedSourceLine(viewer, range.first) ?: return null
            side = if (first.second == Side.LEFT) DiffSide.LEFT else DiffSide.RIGHT
            val nativeSide = if (side == DiffSide.LEFT) Side.LEFT else Side.RIGHT
            val mapped = range.map { viewer.transferLineFromOnesideStrict(nativeSide, it) }
            if (mapped.any { it < 0 } || mapped.zipWithNext().any { (a, b) -> b != a + 1 }) return null
            start = mapped.first() + 1; end = mapped.last() + 1
        }
        val anchor = LineAnchor(review.snapshot.pr.headSha, review.file.path, side, start, end)
        if (runCatching { DiffAnchors.validateNew(anchor, review.file) }.isFailure) return null
        val code = e.document.charsSequence.subSequence(e.document.getLineStartOffset(range.first), e.document.getLineEndOffset(range.last)).toString()
        return CommentTarget(anchor, code)
    }
    private fun clearGutter(e: Editor) { gutters.remove(e)?.second?.takeIf { it.isValid }?.let { e.markupModel.removeHighlighter(it) } }
    private fun showGutter(e: Editor, hoverLine: Int) {
        val target = target(e, hoverLine)
        if (gutters[e]?.first == target) return
        clearGutter(e)
        if (target == null) return
        val line = displayLine(target.anchor.side, target.anchor.endLine)
        if (line !in 0 until e.document.lineCount) return
        val highlighter = e.markupModel.addLineHighlighter(line, HighlighterLayer.ADDITIONAL_SYNTAX, null)
        highlighter.gutterIconRenderer = object : GutterIconRenderer() {
            override fun getIcon() = ProStackedIcons.AddComment
            override fun getTooltipText() = if (target.anchor.startLine == target.anchor.endLine) "Comment on line ${target.anchor.endLine}" else "Comment on lines ${target.anchor.startLine}–${target.anchor.endLine}"
            override fun isNavigateAction() = true
            override fun getClickAction() = object : DumbAwareAction() { override fun actionPerformed(event: AnActionEvent) { compose(target) } }
            override fun equals(other: Any?) = other === this
            override fun hashCode() = System.identityHashCode(this)
        }
        gutters[e] = target to highlighter
    }
    private fun installMouseActions(e: Editor) {
        e.addEditorMouseMotionListener(object : EditorMouseMotionListener {
            override fun mouseMoved(event: EditorMouseEvent) { if (event.inlay == null) showGutter(e, event.logicalPosition.line) }
            override fun mouseDragged(event: EditorMouseEvent) = showGutter(e, event.logicalPosition.line)
        }, this)
        e.selectionModel.addSelectionListener(object : SelectionListener {
            override fun selectionChanged(event: SelectionEvent) { showGutter(e, e.caretModel.logicalPosition.line) }
        }, this)
        val leaveTimer = Timer(80) {
            withEditorAccess {
                if (!disposed && !e.isDisposed && !e.selectionModel.hasSelection() && e.contentComponent.mousePosition == null && (e.gutter as? JComponent)?.mousePosition == null) clearGutter(e)
            }
        }.apply { isRepeats = false }
        Disposer.register(this) { leaveTimer.stop() }
        e.addEditorMouseListener(object : EditorMouseListener {
            override fun mouseExited(event: EditorMouseEvent) { leaveTimer.restart() }
            override fun mousePressed(event: EditorMouseEvent) { popup(event) }
            override fun mouseReleased(event: EditorMouseEvent) { popup(event) }
            private fun popup(event: EditorMouseEvent) {
                if (!event.mouseEvent.isPopupTrigger || event.inlay != null) return
                val selected = target(e, event.logicalPosition.line) ?: return
                val group = DefaultActionGroup()
                group.add(object : DumbAwareAction("Add comment", null, ProStackedIcons.AddComment) { override fun actionPerformed(event: AnActionEvent) { compose(selected) } })
                if (selected.anchor.side == DiffSide.RIGHT) group.add(object : DumbAwareAction("Suggest a change", null, com.intellij.icons.AllIcons.Actions.Edit) { override fun actionPerformed(event: AnActionEvent) { compose(selected, true) } })
                ActionManager.getInstance().createActionPopupMenu("ProStacked.Diff", group).component.show(e.contentComponent, event.mouseEvent.x, event.mouseEvent.y)
                event.consume()
            }
        }, this)
    }
    override fun dispose() {
        disposed = true; unsubscribe()
        gutters.keys.toList().forEach(::clearGutter)
        cards.values.forEach { clearOutline(it); it.inlay?.takeIf { inlay -> inlay.isValid }?.let(Disposer::dispose) }; cards.clear()
        threads.forEach { if (it.isValid) Disposer.dispose(it) }; threads.clear()
        threadPanels.clear()
    }
}

/** Map a unified-view line to its source side, preferring the new side for unchanged context lines. */
internal fun unifiedSourceLine(viewer: UnifiedDiffViewer, line: Int): Pair<Int, Side>? {
    val right = viewer.transferLineFromOnesideStrict(Side.RIGHT, line)
    if (right >= 0) return right to Side.RIGHT
    val left = viewer.transferLineFromOnesideStrict(Side.LEFT, line)
    return if (left >= 0) left to Side.LEFT else null
}
