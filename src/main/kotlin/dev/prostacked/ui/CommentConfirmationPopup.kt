package dev.prostacked.ui

import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.*

internal typealias CommentConfirmation = (JComponent, String, String, String, () -> Unit) -> Unit

/** The same compact, native popup for local deletion, publication and AI assessment dismissal. */
internal fun showCommentConfirmation(owner: JComponent, title: String, message: String, caption: String, confirm: () -> Unit) {
    if (!owner.isShowing) return
    var popup: JBPopup? = null
    val panel = CommentConfirmationPanel(title, message, caption, { popup?.cancel() }) {
        if (owner.isShowing) { popup?.closeOk(null); confirm() }
    }
    val window = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel.cancelButton)
        .setRequestFocus(true).setFocusable(true).setMovable(false).setResizable(false)
        .setCancelOnClickOutside(true).setCancelOnWindowDeactivation(true).setCancelKeyEnabled(true)
        .createPopup()
    popup = window
    val ownerVisibility = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && !owner.isShowing) window.cancel()
    }
    owner.addHierarchyListener(ownerVisibility)
    window.addListener(object : JBPopupListener {
        override fun onClosed(event: LightweightWindowEvent) { owner.removeHierarchyListener(ownerVisibility) }
    })
    window.showUnderneathOf(owner)
}

internal class CommentConfirmationPanel(title: String, message: String, caption: String, cancel: () -> Unit, confirm: () -> Unit) :
    JPanel(BorderLayout(JBUI.scale(12), 0)) {
    val cancelButton = JButton("Cancel")
    private var answered = false
    init {
        border = JBUI.Borders.empty(16)
        getAccessibleContext().accessibleName = title
        add(JBLabel(Messages.getQuestionIcon()).apply { verticalAlignment = SwingConstants.TOP }, BorderLayout.WEST)
        val content = JPanel(BorderLayout(0, JBUI.scale(10))).apply { isOpaque = false }
        content.add(JBLabel(title).apply { font = font.deriveFont(Font.BOLD) }, BorderLayout.NORTH)
        content.add(JBTextArea(message, ((message.length + 37) / 38).coerceAtLeast(2), 28).apply {
            lineWrap = true; wrapStyleWord = true; isEditable = false; isFocusable = false; isOpaque = false
            font = UIManager.getFont("Label.font").deriveFont(Font.PLAIN); border = JBUI.Borders.empty()
        })
        fun answer(action: () -> Unit) { if (!answered) { answered = true; action() } }
        content.add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
            isOpaque = false; border = JBUI.Borders.emptyTop(6)
            add(cancelButton.apply { addActionListener { answer(cancel) } })
            add(JButton(caption).apply {
                putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, true)
                addActionListener { answer(confirm) }
            })
        }, BorderLayout.SOUTH)
        add(content)
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "cancelConfirmation")
        actionMap.put("cancelConfirmation", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { answer(cancel) }
        })
    }
}
