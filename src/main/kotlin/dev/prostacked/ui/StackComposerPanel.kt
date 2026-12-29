package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.*
import com.intellij.util.ui.JBUI
import dev.prostacked.core.displayStackCommand
import dev.prostacked.core.pinned
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*
import javax.swing.event.DocumentEvent

/** Recency and origin of the composer's branches; names missing here are shown without detail. */
internal data class ComposerBranches(val updated: Map<String, Long> = emptyMap(), val remoteOnly: Set<String> = emptySet(),
                                     val current: String? = null, val defaultBranch: String? = null)

/**
 * Branches are picked from the repository, most recent first; a typed name adds an explicitly new branch to the plan.
 * The current branch is offered first when it can become a layer, and remote-only branches are tracked locally on submit.
 */
internal class StackComposerPanel(private val branches: List<String>, defaultBase: String,
                                  private val excluded: Set<String> = emptySet(), private val addingLayers: Boolean = false,
                                  private val existingStack: dev.prostacked.core.PrStack? = null, service: WorkspaceService? = null,
                                  private val details: ComposerBranches = ComposerBranches()) : JPanel(BorderLayout(0, JBUI.scale(10))) {
    val base = SearchableBranchComboBox(branches.pinned(details.defaultBranch) { it }) { branchDetail(it, forBase = true) }
        .apply { selectedItem = defaultBase; isEnabled = !addingLayers }
    private val initialBase = base.selectedItem as? String ?: ""
    val search = SearchTextField(false).apply { textEditor.emptyText.text = "Search branches or type a new branch name" }
    private var counts = emptyMap<String, dev.prostacked.core.StackLayerCounts>()
    private val metrics = service?.let { StackPreviewCounts(this, it, existingStack) { result -> counts = result; layers.repaint() } }
    private val availableModel = DefaultListModel<String>()
    val available = JBList(availableModel)
    private val layerModel = DefaultListModel<String>()
    private val previewModel = DefaultListModel<String>()
    val layers = JBList(previewModel)
    private val command = DialogCommandText()
    private val commandFooter = commandPreview(command).apply {
        preferredSize = JBUI.size(510, if (addingLayers) 70 else 36); minimumSize = preferredSize.let { Dimension(0, it.height) }
    }
    val error = JBLabel().apply { foreground = com.intellij.ui.JBColor.RED }
    val add = JButton("Add layer").apply { addActionListener { addChoice(available.selectedValue ?: search.text.trim()) } }
    private val moveUp = iconButton(AllIcons.Actions.MoveUp, "Move up") { move(-1) }.apply { toolTipText = "Move layer toward the top" }
    private val moveDown = iconButton(AllIcons.Actions.MoveDown, "Move down") { move(1) }.apply { toolTipText = "Move layer toward the base" }
    private val removeLayer = button("Remove") {
        layers.selectedValuesList.forEach(layerModel::removeElement); refreshBranches()
    }
    private fun updatePreviewActions() {
        val index = layerModel.indexOf(layers.selectedValue)
        moveUp.isEnabled = index >= 0 && index < layerModel.size() - 1
        moveDown.isEnabled = index > 0
        removeLayer.isEnabled = index >= 0
    }
    var onPlanChanged: () -> Unit = {}
    val plan get() = layerModel.elements().toList()
    /** Planned layers that exist only on the remote; submitting creates local branches tracking them. */
    val remotePlan get() = plan.filter { it in details.remoteOnly }
    internal fun branchDetail(name: String, forBase: Boolean): String? = listOfNotNull(
        when (name) { details.current -> "current"; details.defaultBranch.takeIf { forBase } -> "default"; else -> null },
        "remote".takeIf { name in details.remoteOnly },
        details.updated[name]?.takeIf { it > 0 }?.let { relativeDate(it * 1000) }).joinToString(" · ").ifEmpty { null }
    val baseBranch get() = base.selectedItem as? String ?: ""
    fun hasUnsavedChanges() = baseBranch != initialBase || plan.isNotEmpty() || search.text.isNotBlank()

    init {
        border = JBUI.Borders.empty(6); preferredSize = JBUI.size(580, 440)
        add(JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            add(JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
                add(JBLabel("Based on").apply { labelFor = base }, BorderLayout.WEST)
                add(base, BorderLayout.CENTER)
            }, BorderLayout.NORTH)
            add(search, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        val chosen = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JBLabel("Stack preview"), BorderLayout.NORTH)
            add(JBScrollPane(layers))
            add(JPanel(java.awt.GridLayout(1, 3, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(moveUp); add(moveDown); add(removeLayer)
            }, BorderLayout.SOUTH)
        }
        // Stack the lists vertically when the tool window is too narrow for two columns.
        add(object : JPanel(java.awt.GridLayout(1, 2, JBUI.scale(12), JBUI.scale(10))) {
            override fun doLayout() {
                (layout as java.awt.GridLayout).rows = if (!addingLayers && width < JBUI.scale(540)) 2 else 1
                super.doLayout()
            }
        }.apply {
            isOpaque = false
            add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                add(JBLabel("Branches"), BorderLayout.NORTH)
                add(JBScrollPane(available)); add(add, BorderLayout.SOUTH)
            })
            add(chosen)
        })
        val hint = if (addingLayers) JBLabel("Adds layers above the stack's top branch and checks out the new top.")
            else JBLabel("Creation checks out the top layer.").apply { border = JBUI.Borders.emptyBottom(6) }
        add(column(error, hint, commandFooter), BorderLayout.SOUTH)
        available.fixedCellWidth = 0 // Fit the viewport so names shorten instead of scrolling sideways.
        available.selectionMode = ListSelectionModel.SINGLE_SELECTION
        available.cellRenderer = object : com.intellij.ui.ColoredListCellRenderer<String>() {
            override fun customizeCellRenderer(list: JList<out String>, value: String?, index: Int, selected: Boolean, focus: Boolean) {
                val name = value.orEmpty()
                val detail = branchDetail(name, forBase = false)?.let { "  $it" }.orEmpty()
                icon = AllIcons.Vcs.Branch
                val metrics = list.getFontMetrics(list.font)
                val taken = AllIcons.Vcs.Branch.iconWidth + metrics.stringWidth(detail) + JBUI.scale(28)
                append(middleEllipsis(name, metrics, if (list.width > 0) (list.width - taken).coerceAtLeast(JBUI.scale(80)) else Int.MAX_VALUE))
                if (detail.isNotEmpty()) append(detail, com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES)
                getAccessibleContext().accessibleName = name + detail
                toolTipText = com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(name) +
                    (details.updated[name]?.takeIf { it > 0 }?.let { " · Last activity " + exactDate(it * 1000) }.orEmpty())
            }
        }
        available.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) { if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) available.selectedValue?.let(::addChoice) }
        })
        search.addDocumentListener(object : DocumentAdapter() { override fun textChanged(e: DocumentEvent) = refreshBranches() })
        search.textEditor.addActionListener { addChoice(available.selectedValue ?: search.text.trim()) }
        base.addActionListener { layerModel.removeElement(baseBranch); error.text = baseProblem().orEmpty(); refreshBranches() }
        layers.cellRenderer = StackComposerPreviewRenderer(
            { existingStack?.base ?: baseBranch }, { plan.toSet() }, { branches.toSet() }, { counts })
        layers.fixedCellWidth = 0
        layers.selectionMode = ListSelectionModel.SINGLE_SELECTION
        layers.addListSelectionListener { updatePreviewActions() }
        error.text = baseProblem().orEmpty()
        refreshBranches()
    }
    /** `gh stack` can't tell two stacks apart when a branch is a layer in one and the base of the other. */
    fun baseProblem(occupied: Set<String> = excluded): String? {
        if (addingLayers || baseBranch !in occupied) return null
        val name = middleEllipsis(baseBranch, error.getFontMetrics(error.font), JBUI.scale(220))
        return "<html>${com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(name)} is already in a stack.<br>" +
            "To build on it, open that stack and use Add layer.</html>"
    }
    fun addChoice(name: String) {
        val problem = when {
            name.isBlank() -> "Select a branch or enter a new name."
            name == baseBranch -> "The base cannot also be a layer."
            name in excluded -> "This branch already belongs to a stack."
            layerModel.contains(name) -> "That branch is already selected."
            else -> null
        }
        error.text = (problem ?: baseProblem()).orEmpty()
        if (problem == null) { layerModel.addElement(name); search.text = ""; refreshBranches() }
    }
    fun validationError(): String? = if (baseBranch.isBlank()) "Select a base branch." else baseProblem() ?: if (plan.isEmpty()) "Add at least one layer." else null
    private fun move(delta: Int) {
        val value = layers.selectedValue ?: return
        val index = layerModel.indexOf(value)
        // The preview is top-first; the execution plan remains bottom-first.
        val target = index - delta
        if (index >= 0 && target in 0 until layerModel.size()) {
            layerModel.remove(index); layerModel.add(target, value)
            refreshPreview()
            layers.setSelectedValue(value, true)
        }
    }
    private fun refreshPreview() {
        val commands = if (addingLayers) plan.ifEmpty { listOf(null) }.map { listOf("gh", "stack", "add") + listOfNotNull(it) }
            else listOf(listOf("gh", "stack", "init", "--base", baseBranch) + plan)
        command.text = commands.joinToString("\n", transform = ::displayStackCommand) + if (plan.isEmpty()) " <branch>" else ""
        command.caretPosition = 0
        val selected = layers.selectedValue
        previewModel.clear()
        (existingStack?.layers.orEmpty().map { it.branch } + plan).asReversed().forEach(previewModel::addElement)
        previewModel.addElement(existingStack?.base ?: baseBranch)
        if (selected != null) layers.setSelectedValue(selected, false)
        updatePreviewActions()
        onPlanChanged()
        counts = emptyMap()
        metrics?.request(existingStack?.base ?: baseBranch, existingStack?.layers.orEmpty().map { it.branch } + plan)
    }
    private fun refreshBranches() {
        refreshPreview()
        val selected = available.selectedValue
        availableModel.clear()
        branches.pinned(details.current) { it }.filter { it != baseBranch && it !in excluded && !layerModel.contains(it) && it.contains(search.text.trim(), true) }.forEach(availableModel::addElement)
        if (selected != null) available.setSelectedValue(selected, false)
        add.text = if (search.text.isNotBlank() && search.text.trim() !in branches && available.selectedValue == null) "Add new branch" else "Add layer"
    }
}
