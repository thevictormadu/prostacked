package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.UnknownFileType
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.dsl.listCellRenderer.LcrInitParams
import com.intellij.ui.dsl.listCellRenderer.listCellRenderer
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.event.*
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import javax.swing.*
import javax.swing.event.DocumentEvent

internal sealed interface ContextChoice {
    val label: String
    val drillDown: Boolean
}

internal enum class ContextSource(override val label: String, override val drillDown: Boolean) : ContextChoice {
    PROJECT("Project Files and Folders", true),
    LOCAL("Upload from Local Machine…", false)
}

internal data class ContextEntry(val path: Path, val folder: Boolean) : ContextChoice {
    override val label get() = path.fileName.toString()
    override val drillDown get() = folder
}

/** Blank search browses one level. Search descends from the current folder without following links. */
internal fun contextEntries(root: Path, query: String, cancelled: () -> Boolean = { false }): List<ContextEntry> {
    val entries = mutableListOf<ContextEntry>()
    val term = query.trim()
    Files.walkFileTree(root, emptySet(), if (term.isEmpty()) 1 else Int.MAX_VALUE,
        object : SimpleFileVisitor<Path>() {
            private fun visit(path: Path, folder: Boolean): FileVisitResult {
                if (cancelled()) return FileVisitResult.TERMINATE
                if (path == root) return FileVisitResult.CONTINUE
                if (path.fileName.toString() == ".git") return FileVisitResult.SKIP_SUBTREE
                if (root.relativize(path).toString().contains(term, ignoreCase = true)) {
                    entries.add(ContextEntry(path, folder))
                    if (term.isNotEmpty() && entries.size == 200) return FileVisitResult.TERMINATE
                }
                return FileVisitResult.CONTINUE
            }
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes) = visit(dir, true)
            override fun visitFile(file: Path, attrs: BasicFileAttributes) =
                if (attrs.isDirectory || attrs.isRegularFile) visit(file, attrs.isDirectory) else FileVisitResult.CONTINUE
            override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult {
                if (file == root) throw exc
                return FileVisitResult.CONTINUE
            }
        })
    return entries.sortedWith(compareBy<ContextEntry>({ !it.folder }, { it.path.fileName.toString().lowercase() }))
}

internal fun contextFileIcon(type: FileType): Icon =
    if (type === UnknownFileType.INSTANCE) AllIcons.FileTypes.Text else type.icon ?: AllIcons.FileTypes.Text

internal class ProjectContextPicker(
    private val root: Path,
    private val upload: () -> Unit,
    private val attach: (Path) -> Unit,
) : JPanel(BorderLayout()) {
    private val search = SearchTextField(false)
    private var directory: Path? = null
    private val back = button("") { navigate(directory?.takeUnless { it == root }?.parent) }.apply {
        icon = AllIcons.General.ArrowLeft
        isContentAreaFilled = false
        isBorderPainted = false
        preferredSize = JBUI.size(26, 26)
    }
    private val model = DefaultListModel<ContextChoice>()
    private val list = JBList(model).apply {
        fixedCellWidth = 0
        fixedCellHeight = JBUI.scale(26)
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = listCellRenderer<ContextChoice> {
            selectionColor = UIManager.getColor("List.selectionBackground")
            val item = value
            val image = when (item) {
                ContextSource.PROJECT -> AllIcons.Nodes.Project
                ContextSource.LOCAL -> AllIcons.Nodes.Folder
                is ContextEntry -> if (item.folder) AllIcons.Nodes.Folder
                    else contextFileIcon(FileTypeManager.getInstance().getFileTypeByFileName(item.label))
            }
            icon(image)
            text(item.label)
            if (item is ContextEntry) {
                val location = root.relativize(if (item.folder) item.path else item.path.parent).toString()
                if (location.isNotEmpty()) text(location) {
                    align = LcrInitParams.Align.RIGHT
                    if (!this@listCellRenderer.selected) foreground = UIUtil.getContextHelpForeground()
                }
            }
            if (item.drillDown) icon(AllIcons.General.ArrowRight) { align = LcrInitParams.Align.RIGHT }
        }
    }
    private val folder = ActionLink("Attach this folder").apply {
        isVisible = false
        addActionListener { directory?.let(::select) }
    }
    private lateinit var dismiss: () -> Unit
    private var worker: SwingWorker<List<ContextEntry>, Unit>? = null
    private val delay = Timer(160) { load() }.apply { isRepeats = false }

    init {
        border = JBUI.Borders.customLine(com.intellij.ui.JBColor.border())
        back.isFocusable = false
        add(JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            border = JBUI.Borders.empty(4, 6)
            add(back, BorderLayout.WEST)
            add(search)
        }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply {
            border = JBUI.Borders.compound(JBUI.Borders.customLine(com.intellij.ui.JBColor.border(), 1, 0, 0, 0), JBUI.Borders.empty(6, 4))
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        })
        add(folder, BorderLayout.SOUTH)
        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                worker?.cancel(true)
                model.clear()
                delay.restart()
            }
        })
        installContextHover(list)
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val i = list.locationToIndex(e.point)
                if (SwingUtilities.isLeftMouseButton(e) && i >= 0 && list.getCellBounds(i, i).contains(e.point)) open(model[i])
            }
        })
        fun bind(component: JComponent, key: String, action: () -> Unit) {
            component.inputMap.put(KeyStroke.getKeyStroke(key), key)
            component.actionMap.put(key, object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent) = action()
            })
        }
        registerKeyboardAction({ dismiss() }, KeyStroke.getKeyStroke("ESCAPE"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
        bind(list, "RIGHT") { list.selectedValue?.takeIf { it.drillDown }?.let(::open) }
        bind(list, "LEFT") { if (back.isVisible) back.doClick() }
        for (component in listOf(search.textEditor, list)) {
            bind(component, "ENTER") { list.selectedValue?.let(::open) }
            bind(component, "alt LEFT") { if (back.isVisible) back.doClick() }
            for ((key, step) in listOf("UP" to -1, "DOWN" to 1)) bind(component, key) {
                if (!model.isEmpty) {
                    list.selectedIndex = (list.selectedIndex + step).coerceIn(0, model.size() - 1)
                    list.ensureIndexIsVisible(list.selectedIndex)
                }
            }
        }
    }
    fun showAt(anchor: JComponent) {
        dismiss = showContextOverlay(anchor, this)
        navigate(null)
    }
    override fun removeNotify() {
        delay.stop()
        worker?.cancel(true)
        super.removeNotify()
    }
    private fun select(path: Path) {
        dismiss()
        attach(path)
    }
    private fun open(entry: ContextChoice) {
        when (entry) {
            ContextSource.PROJECT -> navigate(root)
            ContextSource.LOCAL -> {
                dismiss()
                upload()
            }
            is ContextEntry -> if (entry.folder) navigate(entry.path) else select(entry.path)
        }
    }
    private fun navigate(path: Path?) {
        directory = path
        back.isVisible = path != null
        back.toolTipText = if (path == root) "Back to attachment options" else "Parent folder"
        folder.isVisible = path != null && path != root
        folder.text = "Attach folder · ${path?.fileName ?: ""}"
        val hint = if (path == null) "Search context to add" else "Search project files and folders"
        search.textEditor.emptyText.text = hint
        search.textEditor.accessibleContext.accessibleName = hint
        search.text = ""
        delay.stop()
        preferredSize = JBUI.size(350, if (path == null) 108 else 290)
        load()
        if (isShowing) {
            parent.doLayout()
            parent.repaint()
            focusSearch()
        }
    }
    private fun focusSearch() {
        SwingUtilities.invokeLater {
            if (search.isShowing) search.textEditor.requestFocusInWindow()
        }
    }
    private fun load() {
        worker?.cancel(true)
        val base = directory
        val term = search.text
        model.clear()
        if (base == null) {
            list.emptyText.text = "No matching options"
            model.addAll(ContextSource.entries.filter { it.label.contains(term.trim(), ignoreCase = true) })
            if (!model.isEmpty) list.selectedIndex = 0
            return
        }
        list.emptyText.text = "Searching…"
        worker = object : SwingWorker<List<ContextEntry>, Unit>() {
            override fun doInBackground() = contextEntries(base, term) { isCancelled }
            override fun done() {
                if (isCancelled || !isShowing) return
                runCatching { get() }.onSuccess {
                    list.emptyText.text = "No matching files or folders"
                    model.addAll(it)
                    if (it.isNotEmpty()) { list.selectedIndex = 0; list.ensureIndexIsVisible(0) }
                }.onFailure { list.emptyText.text = "Could not read this folder" }
            }
        }.also { it.execute() }
    }
}

internal fun installContextHover(list: JList<*>) {
    list.addMouseMotionListener(object : MouseMotionAdapter() {
        override fun mouseMoved(e: MouseEvent) {
            val index = list.locationToIndex(e.point)
            if (index >= 0 && list.getCellBounds(index, index).contains(e.point)) list.selectedIndex = index
        }
    })
}

internal fun showContextOverlay(anchor: JComponent, content: JComponent): () -> Unit {
    // Keep the editor in the modal dialog's own focus hierarchy, including on macOS.
    val layers = anchor.rootPane.layeredPane
    val overlay = object : JPanel(null) {
        override fun doLayout() {
            val point = SwingUtilities.convertPoint(anchor, 0, anchor.height, this)
            val size = content.preferredSize
            val w = minOf(width, size.width)
            val h = minOf(height, size.height)
            content.setBounds(point.x.coerceIn(0, width - w),
                point.y.coerceIn(0, height - h), w, h)
        }
    }
    overlay.isOpaque = false
    overlay.setBounds(0, 0, layers.width, layers.height)
    overlay.add(content)
    val resize = object : ComponentAdapter() {
        override fun componentResized(e: ComponentEvent) {
            overlay.setBounds(0, 0, layers.width, layers.height)
        }
    }
    layers.addComponentListener(resize)
    val dismiss: () -> Unit = {
        layers.removeComponentListener(resize)
        layers.remove(overlay)
        layers.repaint()
        anchor.requestFocusInWindow()
    }
    overlay.addMouseListener(object : MouseAdapter() {
        override fun mousePressed(e: MouseEvent) = dismiss()
    })
    layers.add(overlay, JLayeredPane.POPUP_LAYER, 0)
    return dismiss
}
