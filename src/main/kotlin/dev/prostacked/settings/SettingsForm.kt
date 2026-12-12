package dev.prostacked.settings

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.*
import javax.swing.*

/** One column that always follows the viewport width, including long notes and text fields. */
internal class SettingsForm : JPanel(com.intellij.ui.components.panels.VerticalLayout(0)), Scrollable {
    init { border = JBUI.Borders.empty(12) }
    private fun addRow(component: JComponent, top: Int, bottom: Int) {
        component.minimumSize = Dimension(0, component.minimumSize.height)
        add(JPanel(BorderLayout()).apply {
            isOpaque = false; border = JBUI.Borders.empty(top, 0, bottom, 0)
            add(component)
        })
    }
    fun row(label: String, component: JComponent) {
        if (label.isNotBlank()) addRow(JBLabel(label).apply { labelFor = component }, 8, 4)
        addRow(component, if (label.isBlank()) 4 else 0, 8)
    }
    fun note(text: String) = addRow(JBTextArea(text).apply {
        isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
        foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground(); font = UIManager.getFont("Label.font")
    }, 4, 10)
    fun finish() = Unit
    override fun getPreferredScrollableViewportSize() = preferredSize
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = height > preferredSize.height
    override fun getScrollableUnitIncrement(r: Rectangle, orientation: Int, direction: Int) = JBUI.scale(24)
    override fun getScrollableBlockIncrement(r: Rectangle, orientation: Int, direction: Int) = r.height
}
