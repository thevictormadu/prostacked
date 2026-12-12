package dev.prostacked.ui

import com.intellij.diff.*
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer
import com.intellij.diff.tools.util.base.DiffViewerBase
import com.intellij.diff.tools.util.base.DiffViewerListener
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer
import com.intellij.diff.util.Side
import com.intellij.openapi.actionSystem.*
import com.intellij.openapi.editor.*
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.ui.JBColor
import dev.prostacked.core.*
import java.awt.Graphics
import java.awt.Rectangle
import javax.swing.SwingUtilities

internal data class DiffReviewContext(val service: WorkspaceService, val file: ChangedFile, val snapshot: ReviewSnapshot,
                                      val comment: (LineAnchor, String) -> Unit, val thread: (ReviewThread) -> Unit,
                                      val draft: (ReviewDraft) -> Unit) {
    companion object { val KEY = Key.create<DiffReviewContext>("prostacked.review") }
}
class ReviewDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val review = request.getUserData(DiffReviewContext.KEY) ?: return
        val inserted = mutableListOf<Inlay<*>>()
        fun editor(side: DiffSide): Editor? = when (viewer) {
            is TwosideTextDiffViewer -> if (side == DiffSide.LEFT) viewer.editor1 else viewer.editor2
            is UnifiedDiffViewer -> viewer.editor
            else -> null
        }
        fun displayLine(side: DiffSide, line: Int): Int = when (viewer) {
            is UnifiedDiffViewer -> viewer.transferLineToOnesideStrict(if (side == DiffSide.LEFT) Side.LEFT else Side.RIGHT, line - 1)
            else -> line - 1
        }
        fun install() {
            inserted.forEach { Disposer.dispose(it) }; inserted.clear()
            fun card(side: DiffSide, line: Int, text: String, action: () -> Unit) {
                val e = editor(side) ?: return
                val position = displayLine(side, line)
                if (e.isDisposed || position !in 0 until e.document.lineCount) return
                val inlay = e.inlayModel.addBlockElement(e.document.getLineEndOffset(position), true, false, 1, CommentRenderer(text, action))
                if (inlay != null) inserted.add(inlay)
            }
            review.snapshot.threads.filter { it.path == review.file.path && !it.outdated && !it.resolved && it.line != null }.forEach { thread ->
                val last = thread.comments.lastOrNull()
                card(thread.side, thread.line!!, "${last?.author.orEmpty()} · ${thread.comments.size} comment(s)\n${last?.body.orEmpty()}\nReply · Analyze · Fix — click to open thread") { review.thread(thread) }
            }
            review.service.drafts().filter { it.kind == DraftKind.INLINE && it.anchor?.path == review.file.path && it.state != DraftState.PUBLISHED && it.anchor.commit == review.snapshot.pr.headSha }.forEach { draft ->
                val a = draft.anchor!!
                card(a.side, a.endLine, "PRIVATE ${draft.state} ${if (draft.aiGenerated) "· Copilot" else ""}\n${draft.body}\nClick to edit or mark ready") { review.draft(draft) }
            }
        }
        if (viewer is DiffViewerBase) viewer.addListener(object : DiffViewerListener() { override fun onAfterRediff() { install() } })
        SwingUtilities.invokeLater { install() }
        val editors = listOfNotNull(editor(DiffSide.LEFT), editor(DiffSide.RIGHT)).distinct()
        editors.forEach { e ->
            e.addEditorMouseListener(object : EditorMouseListener {
                override fun mouseClicked(event: EditorMouseEvent) {
                    val hit = inserted.firstOrNull { it.editor == e && it.bounds?.contains(event.mouseEvent.point) == true }
                    (hit?.renderer as? CommentRenderer)?.let { it.action(); event.consume() }
                }
                override fun mouseReleased(event: EditorMouseEvent) {
                    if (!event.mouseEvent.isPopupTrigger) return
                    val selection = e.selectionModel
                    val first = e.document.getLineNumber(if (selection.hasSelection()) selection.selectionStart else e.caretModel.offset)
                    val last = e.document.getLineNumber(if (selection.hasSelection()) (selection.selectionEnd - 1).coerceAtLeast(selection.selectionStart) else e.caretModel.offset)
                    var side = if (viewer is TwosideTextDiffViewer && e == viewer.editor1) DiffSide.LEFT else DiffSide.RIGHT
                    var start = first + 1; var end = last + 1
                    if (viewer is UnifiedDiffViewer) {
                        val map = viewer.transferLineFromOnesideStrict(first) ?: return
                        side = if (map.second == Side.LEFT) DiffSide.LEFT else DiffSide.RIGHT
                        val nativeSide = if (side == DiffSide.LEFT) Side.LEFT else Side.RIGHT
                        val mapped = (first..last).map { viewer.transferLineFromOnesideStrict(nativeSide, it) }
                        if (mapped.any { it < 0 } || mapped.zipWithNext().any { (a,b) -> b != a + 1 }) return
                        start = mapped.first() + 1; end = mapped.last() + 1
                    }
                    val anchor = LineAnchor(review.snapshot.pr.headSha, review.file.path, side, start, end)
                    if (runCatching { DiffAnchors.validate(anchor, review.file) }.isFailure) return
                    val selected = e.document.charsSequence.subSequence(e.document.getLineStartOffset(first), e.document.getLineEndOffset(last)).toString()
                    val group = DefaultActionGroup()
                    group.add(object : AnAction("Add comment on lines $start–$end") { override fun actionPerformed(event: AnActionEvent) { review.comment(anchor, "") } })
                    if (side == DiffSide.RIGHT) group.add(object : AnAction("Suggest change") { override fun actionPerformed(event: AnActionEvent) { review.comment(anchor, "```suggestion\n$selected\n```") } })
                    ActionManager.getInstance().createActionPopupMenu("ProStacked.Diff", group).component.show(e.contentComponent, event.mouseEvent.x, event.mouseEvent.y)
                    event.consume()
                }
            }, viewer)
        }
        Disposer.register(viewer) { inserted.forEach { if (it.isValid) Disposer.dispose(it) }; inserted.clear() }
    }
}
private class CommentRenderer(text: String, val action: () -> Unit) : EditorCustomElementRenderer {
    private val lines = text.lines().flatMap { it.chunked(86).ifEmpty { listOf("") } }.take(12)
    override fun calcWidthInPixels(inlay: Inlay<*>): Int = 640
    override fun calcHeightInPixels(inlay: Inlay<*>): Int = inlay.editor.lineHeight * (lines.size + 1) + 12
    override fun paint(inlay: Inlay<*>, g: Graphics, targetRegion: Rectangle, textAttributes: TextAttributes) {
        g.color = JBColor(0xEDF3FE, 0x293345); g.fillRoundRect(targetRegion.x + 4, targetRegion.y + 4, targetRegion.width - 12, targetRegion.height - 8, 10, 10)
        g.color = JBColor.foreground(); g.font = inlay.editor.contentComponent.font
        lines.forEachIndexed { i, line -> g.drawString(line, targetRegion.x + 14, targetRegion.y + inlay.editor.lineHeight * (i + 1) + 5) }
    }
}
