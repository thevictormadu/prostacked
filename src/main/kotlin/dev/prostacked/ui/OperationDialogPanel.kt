package dev.prostacked.ui

import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.PrStack
import java.awt.*
import javax.swing.*

/** Shared confirmation layout: intent, labeled facts, optional layer preview, then choices. */
internal class OperationDialogPanel(
    description: String,
    facts: List<Pair<String, String>> = emptyList(),
    stack: PrStack? = null,
    affected: List<String> = emptyList(),
    choice: Pair<String, JComponent>? = null,
    command: List<String> = emptyList(),
    service: WorkspaceService? = null,
) : JPanel(VerticalLayout(JBUI.scale(14))) {
    private val commandText = DialogCommandText()
    private val commandFooter = commandPreview(commandText)
    fun updateCommand(arguments: List<String>) {
        commandText.text = dev.prostacked.core.displayStackCommand(arguments)
        commandFooter.isVisible = arguments.isNotEmpty()
        commandText.caretPosition = 0
        revalidate(); repaint()
    }
    init {
        isOpaque = false
        add(dialogParagraph(description))
        if (facts.isNotEmpty()) add(JPanel(GridBagLayout()).apply {
            isOpaque = false
            facts.forEachIndexed { index, (label, value) ->
                add(JBLabel(label).apply { foreground = UIUtil.getContextHelpForeground() }, GridBagConstraints().apply {
                    gridx = 0; gridy = index; anchor = GridBagConstraints.NORTHWEST
                    insets = JBUI.insets(3, 0, 3, 16)
                })
                add(dialogParagraph(value), GridBagConstraints().apply {
                    gridx = 1; gridy = index; weightx = 1.0; fill = GridBagConstraints.HORIZONTAL
                    anchor = GridBagConstraints.NORTHWEST; insets = JBUI.insets(3, 0)
                })
            }
        })
        if (stack != null && affected.isNotEmpty()) {
            add(JBLabel("Affected layers (${affected.size})").apply { font = font.deriveFont(Font.BOLD) })
            val first = stack.layers.indexOfFirst { it.branch == affected.first() }
            val base = if (first > 0) stack.layers[first - 1].branch else stack.base
            val names = affected.asReversed() + base
            val model = JBList<String>(*names.toTypedArray())
            var counts = service?.state?.stackDetails?.layers.orEmpty().mapNotNull { d -> d.counts?.let { d.layer.branch to it } }.toMap()
            val renderer = StackComposerPreviewRenderer({ base }, { affected.toSet() }, { affected.toSet() }, { counts })
            val preview = JPanel(VerticalLayout(0)).apply { background = model.background }
            fun rebuild() {
                preview.removeAll()
                names.forEachIndexed { index, branch -> preview.add(renderer.getListCellRendererComponent(model, branch, index, false, false)) }
                preview.revalidate(); preview.repaint()
            }
            rebuild()
            if (service != null) StackPreviewCounts(this, service, stack) { counts = it; rebuild() }.request(base, affected)
            add(JBScrollPane(preview).apply {
                preferredSize = Dimension(JBUI.scale(520), preview.components.take(6).sumOf { it.preferredSize.height } + JBUI.scale(4))
            })
        }

        choice?.let { (label, control) ->
            add(JPanel(BorderLayout(JBUI.scale(16), 0)).apply {
                isOpaque = false
                add(JBLabel(label).apply { labelFor = control }, BorderLayout.WEST)
                add(control)
            })
        }
        add(commandFooter)
        updateCommand(command)
    }
    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply { width = JBUI.scale(540) }
}

internal fun dialogParagraph(text: String) = JBTextArea(text).apply {
    isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
    font = UIManager.getFont("Label.font")
    border = JBUI.Borders.empty()
    columns = 48
    caretPosition = 0
}

internal fun dialogField(label: String, control: JComponent) = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
    isOpaque = false
    add(JBLabel(label).apply { labelFor = control }, BorderLayout.NORTH)
    add(control)
}
