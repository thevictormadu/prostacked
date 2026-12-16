package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.UnknownFileType
import javax.swing.Icon

internal fun reviewFileIcon(name: String): Icon {
    val type = if (com.intellij.openapi.application.ApplicationManager.getApplication() == null) UnknownFileType.INSTANCE
        else FileTypeManager.getInstance().getFileTypeByFileName(name)
    return contextFileIcon(type)
}

internal fun contextFileIcon(type: FileType): Icon {
    if (type === UnknownFileType.INSTANCE) return AllIcons.FileTypes.Text
    return type.icon?.takeUnless { it === AllIcons.FileTypes.Unknown } ?: AllIcons.FileTypes.Text
}
