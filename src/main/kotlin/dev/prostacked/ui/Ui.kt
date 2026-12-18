package dev.prostacked.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import javax.swing.*

internal fun button(text: String, action: () -> Unit) = JButton(text).apply { addActionListener { runCatching(action).onFailure { com.intellij.openapi.ui.Messages.showErrorDialog(it.message ?: "The action could not be completed.", "ProStacked") } } }
internal fun iconButton(icon: Icon, name: String, action: () -> Unit) = button("", action).apply {
    this.icon = icon; toolTipText = name; accessibleContext.accessibleName = name
}
internal fun row(vararg components: java.awt.Component) = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), JBUI.scale(4))).apply { components.forEach(::add) }
internal fun column(vararg components: java.awt.Component) = JPanel().apply {
    layout = BoxLayout(this, BoxLayout.Y_AXIS); components.forEach { if (it is JComponent) it.alignmentX = 0f; add(it) }
}
internal fun prose(value: String, editable: Boolean = false) = JBTextArea(value).apply {
    font = JBFont.label()
    isEditable = editable; lineWrap = true; wrapStyleWord = true; border = JBUI.Borders.empty(8)
    if (!editable) { isOpaque = false; caretPosition = 0 }
}
internal fun padded(component: JComponent) = JPanel(BorderLayout()).apply { border = JBUI.Borders.empty(10); add(component) }
internal class FormDialog(project: Project, titleText: String, private val content: JComponent, ok: String = "Continue") : DialogWrapper(project) {
    init { title = titleText; setOKButtonText(ok); init() }
    override fun createCenterPanel(): JComponent = standardDialogPanel(content)
}
/** Read-only text viewer; non-modal so the IDE stays usable while it is open. */
internal fun showText(project: Project, title: String, body: String) {
    object : DialogWrapper(project) {
        init { this.title = title; isModal = false; setOKButtonText(dev.prostacked.ProStackedBundle.message("button.close")); init() }
        override fun createCenterPanel(): JComponent = JBScrollPane(prose(body)).apply { preferredSize = JBUI.size(760, 480) }
        override fun createActions() = arrayOf(okAction)
        override fun getDimensionServiceKey() = "ProStacked.TextViewer"
    }.show()
}

/** Adds a link under an empty-state message that runs a registered ProStacked action. */
internal fun com.intellij.util.ui.StatusText.withAction(owner: JComponent, link: String, actionId: String) = apply {
    appendSecondaryText(link, com.intellij.ui.SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
        com.intellij.openapi.actionSystem.ActionManager.getInstance().getAction(actionId)?.let { action ->
            com.intellij.openapi.actionSystem.ActionManager.getInstance().tryToExecute(action, null, owner, "ProStackedEmptyState", true)
        }
    }
}
internal fun confirm(project: Project, title: String, text: String, action: String): Boolean =
    FormDialog(project, title, OperationDialogPanel(text), action).showAndGet()

/** Shared, text-colored navigation control for returning to a parent page. */
internal fun backButton(text: String, action: () -> Unit) = button(text, action).apply {
    icon = com.intellij.icons.AllIcons.General.ChevronLeft
    isContentAreaFilled = false
    isBorderPainted = false
    isOpaque = false
    foreground = UIManager.getColor("Label.foreground")
    border = JBUI.Borders.empty(4, 6)
    margin = JBUI.emptyInsets()
    horizontalAlignment = SwingConstants.LEFT
    toolTipText = text
    accessibleContext.accessibleName = text
}

/** Keep parent navigation on its own row above the page's controls. */
internal fun backNavigationRow(back: JComponent) = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
    isOpaque = false
    add(back)
}

internal fun standardDialogPanel(content: JComponent): JComponent = padded(content).apply {
    preferredSize = preferredSize.apply { width = JBUI.scale(580) }
}
