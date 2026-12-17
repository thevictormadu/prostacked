package dev.prostacked.ui

import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Cursor
import java.awt.Font
import javax.swing.JTextArea
import javax.swing.ScrollPaneConstants

/** The same quiet, selectable command footer used by Push Stack. */
internal class DialogCommandText : JTextArea() {
    init {
        isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = false
        font = JBUI.Fonts.create(Font.MONOSPACED, 11)
        foreground = UIUtil.getContextHelpForeground()
        border = JBUI.Borders.empty(2, 0)
        cursor = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR)
        getAccessibleContext().accessibleName = "CLI command preview"
    }
}

internal fun commandPreview(text: DialogCommandText) = JBScrollPane(text).apply {
    isOpaque = false; viewport.isOpaque = false; border = JBUI.Borders.empty()
    horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    preferredSize = JBUI.size(510, 70)
    minimumSize = JBUI.size(0, 70)
}
