package dev.prostacked.settings

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.DocumentAdapter
import java.io.File
import javax.swing.event.DocumentEvent

/** Path field with the IDE file chooser and a warning outline when a typed path is not an executable file. */
internal fun executableField() = TextFieldWithBrowseButton().apply {
    addBrowseFolderListener(null, FileChooserDescriptorFactory.createSingleFileOrExecutableAppDescriptor()
        .withTitle("Select Executable"))
    textField.document.addDocumentListener(object : DocumentAdapter() {
        override fun textChanged(e: DocumentEvent) {
            val problem = pathProblem(text)
            textField.putClientProperty("JComponent.outline", problem?.let { "warning" })
            textField.toolTipText = problem
            textField.repaint()
        }
    })
}

internal fun pathProblem(path: String): String? {
    val value = path.trim()
    if (value.isEmpty()) return null
    val file = File(value)
    return when {
        !file.exists() -> "File not found"
        file.isDirectory && !value.endsWith(".app") -> "Choose an executable file, not a folder"
        !file.canExecute() -> "File is not executable"
        else -> null
    }
}
