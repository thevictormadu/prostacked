package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Iconable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.IconUtil
import java.nio.file.Path
import javax.swing.Icon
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
import java.awt.GridBagLayout
import java.awt.GridBagConstraints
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
internal fun changedFilesTree(project: Project? = null, repositoryRoot: () -> Path? = { null },
                              fileBackground: (String) -> Color? = { null }) = object : Tree() {
    override fun isFileColorsEnabled() = true
    override fun getFileColorFor(value: Any): Color? =
        (value as? FileTreeEntry)?.path?.takeIf(String::isNotEmpty)?.let(fileBackground)
}.apply {
    isRootVisible = false; showsRootHandles = true
    putClientProperty(RenderingHelper.SHRINK_LONG_RENDERER, true)
    selectionModel.selectionMode = javax.swing.tree.TreeSelectionModel.SINGLE_TREE_SELECTION
    cellRenderer = ChangedFilesRenderer { entry -> projectFileIcon(project, repositoryRoot(), entry) }
}

/** The native tree supplies the full row width, independent of folder indentation. */
internal class ChangedFilesRenderer(fileIcon: (FileTreeEntry) -> Icon = ::fallbackFileIcon) : JPanel(BorderLayout(JBUI.scale(8), 0)), TreeCellRenderer {
    private val name = ChangedFileNameRenderer(fileIcon)
    var viewed: Map<String, Boolean?> = emptyMap()
    private val viewedLabel = JBLabel()
    var comments: Map<String, FileCommentIndicators> = emptyMap()
    private val published = JBLabel().apply { icon = IconUtil.scale(AllIcons.General.Balloon, null, 0.75f); iconTextGap = JBUI.scale(3) }
    private val drafts = JBLabel()
    private val added = JBLabel().apply { foreground = JBColor(0x267A43, 0x83C795) }
    private val removed = JBLabel().apply { foreground = JBColor(0xA6474E, 0xDA979C) }
    private val counts = JPanel(GridBagLayout()).apply {
        isOpaque = false
        // Center within the full tree row, including native row padding at any UI scale.
        listOf(viewedLabel, published, drafts, added, removed).forEach { label ->
            add(label, GridBagConstraints().apply {
                gridy = 0; weighty = 1.0
                anchor = GridBagConstraints.CENTER
                insets = JBUI.insets(0, 3)
            })
        }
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
        viewedLabel.text = when (viewed[file?.path]) { true -> "Viewed"; false -> "Unviewed"; null -> "Unknown" }
        viewedLabel.isVisible = file != null && file.path in viewed
        viewedLabel.toolTipText = "File review status: ${viewedLabel.text}"
        val indicators = file?.path?.let { comments[it] } ?: FileCommentIndicators()
        published.isVisible = indicators.published > 0
        published.text = indicators.published.toString()
        val indicatorFont = tree.font.deriveFont(tree.font.size2D * 0.85f)
        viewedLabel.font = indicatorFont
        published.font = indicatorFont; published.foreground = tree.foreground
        published.toolTipText = indicators.publishedDescription
        published.accessibleContext.accessibleName = published.toolTipText
        drafts.isVisible = indicators.drafts > 0
        drafts.icon = if (indicators.aiDrafts > 0) DraftCommentIcons.ai else DraftCommentIcons.human
        drafts.toolTipText = indicators.draftDescription
        drafts.accessibleContext.accessibleName = drafts.toolTipText
        added.font = indicatorFont; removed.font = indicatorFont
        added.text = file?.let { "+${it.additions}" }.orEmpty()
        removed.text = file?.let { "−${it.deletions}" }.orEmpty()
        background = null
        toolTipText = listOfNotNull(name.toolTipText, viewedLabel.toolTipText.takeIf { viewedLabel.isVisible },
            indicators.publishedDescription.takeIf { indicators.published > 0 },
            indicators.draftDescription.takeIf { indicators.drafts > 0 }).joinToString(" · ")
        getAccessibleContext().accessibleName = toolTipText
        return this
    }
}

private class ChangedFileNameRenderer(private val fileIcon: (FileTreeEntry) -> Icon) : ColoredTreeCellRenderer() {
    init { isOpaque = false; isIconOpaque = false }

    override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, focus: Boolean) {
        val entry = ((value as? DefaultMutableTreeNode)?.userObject as? FileTreeEntry) ?: return
        val file = entry.file
        icon = fileIcon(entry)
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

/** Native deferred icons include project/language providers and IDE decorations without indexing in the renderer. */
private fun projectFileIcon(project: Project?, root: Path?, entry: FileTreeEntry): Icon {
    if (project != null && !project.isDisposed && root != null && entry.path.isNotBlank() && entry.file?.status != "removed") {
        val base = root.toAbsolutePath().normalize()
        val path = base.resolve(entry.path).normalize()
        if (path.startsWith(base)) {
            // Do not refresh the filesystem while painting rows; use the IDE's current VFS state.
            val file = LocalFileSystem.getInstance().findFileByNioFile(path)
            if (file != null && file.isValid && file.isDirectory == (entry.file == null))
                return IconUtil.getIcon(file, Iconable.ICON_FLAG_READ_STATUS, project)
        }
    }
    return fallbackFileIcon(entry)
}

private fun fallbackFileIcon(entry: FileTreeEntry): Icon = if (entry.file == null) AllIcons.Nodes.Folder
else FileTypeManager.getInstance().getFileTypeByFileName(entry.name).icon ?: AllIcons.FileTypes.Unknown
