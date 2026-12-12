package dev.prostacked.ui

import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import javax.swing.BorderFactory
import javax.swing.JButton
import java.awt.Cursor

/** Transparent corners and no native shadow against the raised card surface. */
internal fun commentCardButton(caption: String, primary: Boolean = false, nativeStyle: Boolean = false) = JButton(caption).apply {
    cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    isOpaque = false
    putClientProperty("JButton.paintShadow", false)
    if (primary) putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, true)
    else if (!nativeStyle) {
        isContentAreaFilled = false
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(JBColor { if (hasFocus()) JBColor(0x3574F0, 0x3574F0) else JBColor.border() }, JBUI.scale(1), true),
            JBUI.Borders.empty(5, 12))
    }
}
