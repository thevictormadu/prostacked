package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.ui.JBColor
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.treeStructure.Tree
import com.intellij.ui.render.RenderingHelper
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.ChangedFile
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreeCellRenderer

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
/** Let the native tree paint selections and configured scope backgrounds across the row. */
internal fun changedFilesTree(fileBackground: (String) -> Color? = { null }) = object : Tree() {
    override fun isFileColorsEnabled() = true
    override fun getFileColorFor(value: Any): Color? =
        (value as? FileTreeEntry)?.path?.takeIf(String::isNotEmpty)?.let(fileBackground)
}.apply {
    isRootVisible = false; showsRootHandles = true
    putClientProperty(RenderingHelper.SHRINK_LONG_RENDERER, true)
    selectionModel.selectionMode = javax.swing.tree.TreeSelectionModel.SINGLE_TREE_SELECTION
    cellRenderer = ChangedFilesRenderer()
}

/** The native tree supplies the full row width, independent of folder indentation. */
internal class ChangedFilesRenderer : JPanel(BorderLayout(JBUI.scale(8), 0)), TreeCellRenderer {
    private val name = ChangedFileNameRenderer()
    var comments: Map<String, FileCommentIndicators> = emptyMap()
    private val published = JBLabel().apply { icon = AllIcons.General.Balloon; iconTextGap = JBUI.scale(4) }
    private val drafts = JBLabel()
    private val added = JBLabel().apply { foreground = JBColor(0x267A43, 0x83C795) }
    private val removed = JBLabel().apply { foreground = JBColor(0xA6474E, 0xDA979C) }
    private val counts = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
        isOpaque = false
        add(published); add(drafts); add(added); add(removed)
    }
    init {
        isOpaque = false
        border = JBUI.Borders.emptyRight(8)
        add(name, BorderLayout.CENTER)
        add(counts, BorderLayout.EAST)
    }
    override fun getTreeCellRendererComponent(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, focus: Boolean): Component {
        name.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, focus)
        val file = ((value as? DefaultMutableTreeNode)?.userObject as? FileTreeEntry)?.file
        counts.isVisible = file != null
        val indicators = file?.path?.let { comments[it] } ?: FileCommentIndicators()
        published.isVisible = indicators.published > 0
        published.text = indicators.published.toString()
        published.font = tree.font; published.foreground = tree.foreground
        published.toolTipText = indicators.publishedDescription
        published.accessibleContext.accessibleName = published.toolTipText
        drafts.isVisible = indicators.drafts > 0
        drafts.icon = if (indicators.aiDrafts > 0) DraftCommentIcons.ai else DraftCommentIcons.human
        drafts.toolTipText = indicators.draftDescription
        drafts.accessibleContext.accessibleName = drafts.toolTipText
        added.font = tree.font; removed.font = tree.font
        added.text = file?.let { "+${it.additions}" }.orEmpty()
        removed.text = file?.let { "−${it.deletions}" }.orEmpty()
        background = null
        toolTipText = listOfNotNull(name.toolTipText,
            indicators.publishedDescription.takeIf { indicators.published > 0 },
            indicators.draftDescription.takeIf { indicators.drafts > 0 }).joinToString(" · ")
        getAccessibleContext().accessibleName = toolTipText
        return this
    }
}

private class ChangedFileNameRenderer : ColoredTreeCellRenderer() {
    init { isOpaque = false; isIconOpaque = false }

    override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, focus: Boolean) {
        val entry = ((value as? DefaultMutableTreeNode)?.userObject as? FileTreeEntry) ?: return
        val file = entry.file
        icon = if (file == null) AllIcons.Nodes.Folder else FileTypeManager.getInstance().getFileTypeByFileName(file.path).icon
        val color = when (file?.status) {
            null -> tree.foreground
            "added" -> JBColor(0x267A43, 0x83C795)
            "removed" -> JBColor(0xA6474E, 0xDA979C)
            else -> JBColor(0x2866A6, 0x6C9CFA)
        }
        append(entry.name, SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, color))
        toolTipText = file?.let { "${it.path} · ${it.status}${it.previousPath?.let { old -> " · previously $old" }.orEmpty()}" } ?: entry.path
    }
}
