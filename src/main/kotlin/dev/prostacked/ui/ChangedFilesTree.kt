package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.ui.JBColor
import com.intellij.ui.treeStructure.Tree
import dev.prostacked.core.ChangedFile
import java.awt.Component
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeCellRenderer

internal data class FileTreeEntry(val name: String, val path: String, val file: ChangedFile? = null) {
    override fun toString() = name
}
internal fun changedFilesRoot(files: List<ChangedFile>): DefaultMutableTreeNode {
    val root = DefaultMutableTreeNode(FileTreeEntry("${files.size} files", ""))
    val folders = mutableMapOf("" to root)
    files.sortedBy { it.path }.forEach { file ->
        val parts = file.path.split('/')
        var parent = root; var path = ""
        parts.dropLast(1).forEach { part ->
            path = if (path.isEmpty()) part else "$path/$part"
            val folder = folders.getOrPut(path) { DefaultMutableTreeNode(FileTreeEntry(part, path)).also(parent::add) }
            parent = folder
        }
        parent.add(DefaultMutableTreeNode(FileTreeEntry(parts.last(), file.path, file)))
    }
    return root
}
internal fun changedFilesTree() = Tree().apply {
    isRootVisible = false; showsRootHandles = true
    selectionModel.selectionMode = javax.swing.tree.TreeSelectionModel.SINGLE_TREE_SELECTION
    cellRenderer = object : DefaultTreeCellRenderer() {
        override fun getTreeCellRendererComponent(tree: JTree, value: Any, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, focus: Boolean): Component {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus)
            putClientProperty("html.disable", true)
            val entry = (value as DefaultMutableTreeNode).userObject as FileTreeEntry
            val file = entry.file
            text = if (file == null) entry.name else "${entry.name}  +${file.additions} −${file.deletions}"
            icon = if (file == null) AllIcons.Nodes.Folder else FileTypeManager.getInstance().getFileTypeByFileName(file.path).icon
            if (!selected && file != null) foreground = when (file.status) {
                "added" -> JBColor(0x267A43, 0x83C795)
                "removed" -> JBColor(0xA6474E, 0xDA979C)
                else -> JBColor(0x2866A6, 0x6C9CFA)
            }
            toolTipText = file?.let { "${it.path} · ${it.status}${it.previousPath?.let { old -> " · previously $old" }.orEmpty()}" } ?: entry.path
            return this
        }
    }
}
