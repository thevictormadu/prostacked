package dev.prostacked.ui

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.SwingUndoUtil
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent

/** A comment box that is always as tall as its wrapped text, so the page scrolls instead of the box. */
internal class CommentTextArea(text: String, minimumRows: Int, private val changed: () -> Unit) : JBTextArea(text, minimumRows, 0) {
    private var laidOutWidth = 0
    init {
        lineWrap = true; wrapStyleWord = true
        SwingUndoUtil.addUndoRedoActions(this)
        document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                revalidate(); changed()
                // The box grows on the next layout; only then can the page follow the caret.
                if (isFocusOwner) SwingUtilities.invokeLater { SwingUtilities.invokeLater(::revealCaret) }
            }
        })
        addComponentListener(object : ComponentAdapter() {
            // Text wraps differently at another width, which changes the height it needs.
            override fun componentResized(e: ComponentEvent) {
                if (width == laidOutWidth) return
                laidOutWidth = width
                revalidate(); changed()
            }
        })
    }
    private fun revealCaret() {
        if (!isShowing) return
        runCatching { modelToView2D(caretPosition) }.getOrNull()?.let { scrollRectToVisible(it.bounds) }
    }
}
