package dev.prostacked.ui

import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.markup.*
import com.intellij.util.ui.JBUI
import java.awt.*
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Hosts a comment inside a diff. IDE shortcuts look up the component tree for an editor, so without this
 * Backspace, Paste and similar keys act on the read-only diff instead of the comment box.
 */
internal class DiffCommentHost(content: JComponent) : JPanel(BorderLayout()), UiDataProvider {
    init {
        isOpaque = false
        border = JBUI.Borders.emptyBottom(4)
        add(content)
    }
    override fun uiDataSnapshot(sink: DataSink) {
        sink.setNull(CommonDataKeys.EDITOR)
        sink.setNull(CommonDataKeys.HOST_EDITOR)
        sink.setNull(CommonDataKeys.CARET)
        sink.setNull(CommonDataKeys.EDITOR_EVEN_IF_INACTIVE)
        sink.setNull(PlatformDataKeys.COPY_PROVIDER)
        sink.setNull(PlatformDataKeys.CUT_PROVIDER)
        sink.setNull(PlatformDataKeys.PASTE_PROVIDER)
        sink.setNull(PlatformDataKeys.DELETE_ELEMENT_PROVIDER)
    }
}

/** Outlines the lines a comment is about, across the line numbers and the code. */
internal fun addCommentOutline(editor: EditorEx, firstLine: Int, lastLine: Int): RangeHighlighter {
    val document = editor.document
    return editor.markupModel.addRangeHighlighter(document.getLineStartOffset(firstLine), document.getLineEndOffset(lastLine),
        HighlighterLayer.SELECTION + 1, null, HighlighterTargetArea.LINES_IN_RANGE).apply {
        customRenderer = object : CustomHighlighterRenderer {
            override fun paint(editor: Editor, highlighter: RangeHighlighter, g: Graphics) {
                val (top, bottom) = outlineBounds(editor, highlighter)
                paintCommentOutline(g, editor.contentComponent.width, top, bottom, openLeft = !gutterOnRight(editor))
            }
        }
        lineMarkerRenderer = object : LineMarkerRendererEx {
            override fun getPosition() = LineMarkerRendererEx.Position.CUSTOM
            override fun paint(editor: Editor, g: Graphics, r: Rectangle) {
                val highlighter = this@apply
                if (!highlighter.isValid) return
                val (top, bottom) = outlineBounds(editor, highlighter)
                // The left pane's gutter is mirrored; some IDE versions already flip the graphics for it.
                val flipped = (g as Graphics2D).transform.scaleX < 0
                paintCommentOutline(g, r.x + r.width, top, bottom, openLeft = gutterOnRight(editor) && !flipped)
            }
        }
    }
}

private fun gutterOnRight(editor: Editor) =
    (editor as? EditorEx)?.verticalScrollbarOrientation == EditorEx.VERTICAL_SCROLLBAR_LEFT

private fun outlineBounds(editor: Editor, highlighter: RangeHighlighter): Pair<Int, Int> =
    editor.offsetToXY(highlighter.startOffset).y to editor.offsetToXY(highlighter.endOffset).y + editor.lineHeight

/** One half of the outline. The open side runs past the edge, where the other half continues it. */
internal fun paintCommentOutline(g: Graphics, width: Int, top: Int, bottom: Int, openLeft: Boolean) {
    val copy = g.create() as Graphics2D
    try {
        copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        copy.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        val stroke = JBUI.scale(1.5f); val arc = JBUI.scale(8f)
        copy.color = ProStackedColors.focusBorder
        copy.stroke = BasicStroke(stroke)
        copy.clipRect(0, top, width, bottom - top)
        val left = if (openLeft) -arc * 2 else stroke
        val right = if (openLeft) width - stroke else width + arc * 2
        copy.draw(RoundRectangle2D.Float(left, top + stroke / 2, right - left, bottom - top - stroke, arc, arc))
    } finally { copy.dispose() }
}
