package dev.prostacked.ui

import com.intellij.ui.components.JBLabel
import com.intellij.ui.popup.list.SelectablePanel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import javax.swing.*

internal fun popupRow(
    list: JList<*>, active: Boolean, title: String,
    leading: Icon? = null, detail: String? = null, trailing: Icon? = null,
    divider: Boolean = false,
): JComponent {
    val color = if (active) list.selectionForeground else list.foreground
    fun label(value: String) = JBLabel().apply {
        putClientProperty("html.disable", true)
        text = value
        foreground = color
        font = list.font
    }
    val row = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(4, 16)
        add(label(title).apply { icon = leading })
        val suffix = JPanel(BorderLayout(JBUI.scale(8), 0)).apply { isOpaque = false }
        if (!detail.isNullOrEmpty()) {
            val hint = label(detail).apply {
                if (!active) foreground = UIUtil.getContextHelpForeground()
                // Keep space for the filename and drill-down arrow on narrow lists.
                preferredSize = preferredSize.apply { width = minOf(width, list.width / 3) }
            }
            suffix.add(hint)
        }
        if (trailing != null) suffix.add(JBLabel(trailing), BorderLayout.EAST)
        if (suffix.componentCount > 0) add(suffix, BorderLayout.EAST)
    }
    return selectablePopupRow(list, active, row, divider)
}

internal fun selectablePopupRow(
    list: JList<*>, active: Boolean, row: JComponent, divider: Boolean, rowWidth: Int? = null,
): JComponent {
    val item = SelectablePanel.wrap(row).apply {
        background = list.background
        selectionColor = if (active) list.selectionBackground else null
        selectionInsets = JBUI.insets(0, 8)
        selectionArc = JBUI.scale(8)
        if (rowWidth != null) preferredSize = java.awt.Dimension(JBUI.scale(rowWidth), preferredSize.height)
    }
    if (!divider) return item
    return JPanel(BorderLayout()).apply {
        background = list.background
        add(JSeparator(), BorderLayout.NORTH)
        add(item)
    }
}
