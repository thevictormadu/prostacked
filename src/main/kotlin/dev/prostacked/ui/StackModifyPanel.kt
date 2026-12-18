package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.GridLayout
import javax.swing.*

/** Native staged editor. The durable apply backend is shared with its exact, isolated preview. */
internal class StackModifyPanel(private val snapshot: StackEditSnapshot, private val backend: StackModification,
    private val ready: (Boolean) -> Unit) : JPanel(BorderLayout(0, JBUI.scale(10))), AutoCloseable {
    private val edited = snapshot.stack.layers.map { StackEditLayer(it.branch, listOf(it.branch)) }.toMutableList()
    private val model = DefaultListModel<String>()
    private val list = JBList(model)
    private val name = JBTextField().apply { emptyText.text = "New layer name" }
    private val status = dialogParagraph("Calculating changes…")
    private var counts = emptyMap<String, StackLayerCounts>()
    private var generation = 0
    private var token: Cancellation? = null
    private var closed = false
    private var calculating = true
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { job -> Thread(job, "ProStacked stack preview").apply { isDaemon = true } }
    private val delay = Timer(250) { calculate() }.apply { isRepeats = false }
    val plan get() = edited.toList()
    private fun selected() = edited.indexOfFirst { it.branch == list.selectedValue }
    init {
        border = JBUI.Borders.empty(10)
        preferredSize = JBUI.size(560, 460)
        // Wrapped text queried before layout can report thousands of pixels of minimum
        // height. Keep DialogWrapper from expanding the window to that transient size;
        // the center list already scrolls when more layers are present.
        minimumSize = JBUI.size(560, 460)
        add(dialogParagraph("Rearrange layers, insert a new branch, rename, remove, or fold into the layer below. Changes are applied together. Dropped branches and their PRs are kept."), BorderLayout.NORTH)
        list.cellRenderer = StackComposerPreviewRenderer({ snapshot.stack.base }, { edited.map { it.branch }.toSet() },
            { snapshot.stack.layers.map { it.branch }.toSet() }, { counts }, { if (calculating) "Calculating changes…" else "Preview unavailable" })
        list.selectionMode = ListSelectionModel.SINGLE_SELECTION; list.fixedCellWidth = 0
        val moveUp = iconButton(AllIcons.Actions.MoveUp, "Move up") { move(1) }.apply { toolTipText = "Move toward the top" }
        val moveDown = iconButton(AllIcons.Actions.MoveDown, "Move down") { move(-1) }.apply { toolTipText = "Move toward the base" }
        val remove = button("Remove") { val i = selected(); if (i >= 0 && edited.size > 1) { edited.removeAt(i); changed() } }
        val rename = button("Rename") {
            val i = selected()
            if (i >= 0 && validName()) { edited[i] = edited[i].copy(branch = name.text.trim()); name.text = ""; changed() }
        }
        val fold = button("Fold into layer below") {
            val i = selected()
            if (i > 0) { edited[i - 1] = edited[i - 1].copy(sources = edited[i - 1].sources + edited[i].sources); edited.removeAt(i); changed() }
        }
        val insert = button("Add layer") {
            if (validName()) { val i = selected(); edited.add(if (i >= 0) i + 1 else edited.size, StackEditLayer(name.text.trim(), emptyList())); name.text = ""; changed() }
        }
        fun updateButtons() {
            val i = selected(); moveUp.isEnabled = i >= 0 && i < edited.lastIndex; moveDown.isEnabled = i > 0
            remove.isEnabled = i >= 0 && edited.size > 1; rename.isEnabled = i >= 0; fold.isEnabled = i > 0
        }
        list.addListSelectionListener { updateButtons() }
        add(JPanel(BorderLayout(0, JBUI.scale(8))).apply {
            add(JBScrollPane(list))
            add(JPanel(GridLayout(0, 1, 0, JBUI.scale(6))).apply {
                add(row(moveUp, moveDown, remove, fold))
                add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply { add(this@StackModifyPanel.name); add(row(insert, rename), BorderLayout.EAST) })
            }, BorderLayout.SOUTH)
        })
        add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(status, BorderLayout.NORTH)
            // This flow uses Git directly, rather than launching gh-stack's terminal editor.
            add(commandPreview(DialogCommandText().apply { text = "$ git worktree add --detach <temporary-checkout> <base>\n$ git cherry-pick <layer-commits>\n$ git update-ref --stdin" }))
        }, BorderLayout.SOUTH)
        changed(); updateButtons()
    }
    private fun validName(): Boolean {
        val value = name.text.trim()
        if (value.isBlank() || value == snapshot.stack.base || edited.any { it.branch == value }) {
            status.text = "Enter a new, unique branch name."; return false
        }
        return true
    }
    private fun move(delta: Int) {
        val i = selected(); val target = i + delta
        if (i >= 0 && target in edited.indices) { val item = edited.removeAt(i); edited.add(target, item); changed(); list.setSelectedValue(item.branch, true) }
    }
    private fun changed() {
        generation++; calculating = true; token?.cancel(); ready(false); counts = emptyMap()
        val selected = list.selectedValue
        model.clear(); edited.asReversed().forEach { model.addElement(it.branch) }; model.addElement(snapshot.stack.base)
        list.setSelectedValue(selected, false)
        status.text = "Calculating changes against each layer below…"
        delay.restart()
    }
    private fun calculate() {
        val revision = generation; val plan = plan; val cancellation = Cancellation(); token = cancellation
        worker.submit {
            val result = runCatching { backend.preview(snapshot, plan, cancellation) }
            SwingUtilities.invokeLater {
                if (closed || revision != generation) return@invokeLater
                calculating = false
                result.onSuccess {
                    counts = it.counts
                    status.text = "Preview ready. Apply changes updates local branches; Push stack updates GitHub."
                    ready(plan != snapshot.stack.layers.map { layer -> StackEditLayer(layer.branch, listOf(layer.branch)) })
                }.onFailure { status.text = it.message ?: "Could not preview the changes."; ready(false) }
                list.repaint()
            }
        }
    }
    override fun close() { closed = true; delay.stop(); token?.cancel(); worker.shutdown() }
}
