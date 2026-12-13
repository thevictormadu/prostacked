package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.UIManager

/** Native link controls measure their text, avoiding the minimum width/padding of normal buttons. */
internal class CompactFilterControl(
    private val filterName: String,
    popup: (JComponent) -> JBPopup,
    clear: () -> Unit,
) : JPanel(BorderLayout(JBUI.scale(1), 0)) {
    private var hasValue = false
    private val dropdown = ActionLink(filterName).apply {
        addActionListener { popup(this).showUnderneathOf(this) }
        border = JBUI.Borders.empty(2, 0)
        iconTextGap = JBUI.scale(2)
        accessibleContext.accessibleName = "$filterName filter"
    }
    private val remove = ActionLink("").apply {
        icon = AllIcons.General.InlineClose
        border = JBUI.Borders.empty(2, 0)
        toolTipText = "Clear ${filterName.lowercase()} filter"
        accessibleContext.accessibleName = toolTipText
        addActionListener {
            if (hasValue) clear() else popup(dropdown).showUnderneathOf(dropdown)
        }
    }
    init {
        isOpaque = false
        add(dropdown, BorderLayout.CENTER)
        add(remove, BorderLayout.EAST)
        showValue(null)
    }
    fun showValue(value: String?) {
        hasValue = value != null
        dropdown.text = value?.let { it.take(16) + if (it.length > 16) "…" else "" } ?: filterName
        dropdown.foreground = if (value == null) JBColor.namedColor("Label.infoForeground", JBColor(0x73767C, 0x8B8D98))
            else UIManager.getColor("Label.foreground")
        dropdown.toolTipText = "$filterName: ${value ?: if (filterName == "Sort") "Recently updated" else "Any"}"
        remove.icon = if (hasValue) AllIcons.General.InlineClose else AllIcons.General.ChevronDown
        remove.toolTipText = if (hasValue) "Clear ${filterName.lowercase()} filter" else "Choose ${filterName.lowercase()}"
        remove.accessibleContext.accessibleName = remove.toolTipText
        revalidate()
    }
}
