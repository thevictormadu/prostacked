package dev.prostacked.ui

import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JComponent

internal class AiErrorDetails(project: Project, titleText: String, private val details: String) : DialogWrapper(project) {
    init { title = titleText; setOKButtonText("Close"); init() }
    override fun createCenterPanel(): JComponent = JBScrollPane(prose(details)).apply {
        preferredSize = JBUI.size(720, 420)
    }
    override fun createActions(): Array<Action> = arrayOf(object : AbstractAction("Copy details") {
        override fun actionPerformed(e: ActionEvent?) {
            CopyPasteManager.getInstance().setContents(StringSelection(details))
        }
    }, okAction)
}
