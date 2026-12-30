package dev.prostacked.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager

/** Mouse listeners run on EDT without necessarily holding the platform's write-intent lock. */
internal fun saveWorkspaceDocuments() {
    ApplicationManager.getApplication().assertIsDispatchThread()
    WriteIntentReadAction.run { FileDocumentManager.getInstance().saveAllDocuments() }
}

/** Swing timers and SwingUtilities.invokeLater run on EDT without the lock that editor carets and selections require. */
internal fun withEditorAccess(action: () -> Unit) {
    WriteIntentReadAction.run { action() }
}
