package dev.prostacked.ui

import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.PrStack
import dev.prostacked.core.StackPrunePreview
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
    cleanup: StackPruneControl? = null,
    warning: String? = null,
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
        warning?.let {
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(JBLabel(com.intellij.icons.AllIcons.General.Warning).apply { verticalAlignment = SwingConstants.TOP }, BorderLayout.WEST)
                add(dialogParagraph(it))
            })
        }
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
            add(JBLabel("Affected layers (${affected.size})").apply { font = JBFont.label().asBold() })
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
        cleanup?.let { add(it) }
        add(commandFooter)
        updateCommand(command)
    }
    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply { width = JBUI.scale(540) }
}

internal fun dialogParagraph(text: String) = JBTextArea(text).apply {
    isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
    font = JBFont.label()
    border = JBUI.Borders.empty()
    columns = 48
    caretPosition = 0
}

internal fun dialogField(label: String, control: JComponent) = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
    isOpaque = false
    add(JBLabel(label).apply { labelFor = control }, BorderLayout.NORTH)
    add(control)
}

internal class StackPruneControl(
    preview: StackPrunePreview,
    single: Boolean = false,
    switchTo: String? = null,
    skipped: List<String> = emptyList(),
) : JPanel(BorderLayout(0, JBUI.scale(3))) {
    val checkbox = JBCheckBox(if (single) "Delete local branch after merge" else "Delete local branches for merged PRs", false).apply {
        isEnabled = preview.allowed
        border = JBUI.Borders.empty()
        isOpaque = false
    }
    val selected get() = checkbox.isEnabled && checkbox.isSelected

    init {
        isOpaque = false
        add(checkbox, BorderLayout.NORTH)
        val text = preview.blocker ?: buildList {
            if (switchTo != null) add("Switch to $switchTo before deleting the checked-out branch.")
            addAll(preview.heads.keys)
            addAll(skipped)
        }.joinToString("\n").ifEmpty { "No merged local branches to delete." }
        val indent = (checkbox.preferredSize.width - checkbox.getFontMetrics(checkbox.font).stringWidth(checkbox.text)
            - checkbox.insets.right).coerceAtLeast(0)
        val names = dialogParagraph(text).apply {
            columns = 42
            foreground = UIUtil.getContextHelpForeground()
            font = JBUI.Fonts.smallFont()
            setSize(JBUI.scale(510) - indent, Short.MAX_VALUE.toInt())
        }
        val height = minOf(names.preferredSize.height, 4 * names.getFontMetrics(names.font).height)
        add(JBScrollPane(names).apply {
            border = BorderFactory.createEmptyBorder(0, indent, 0, 0)
            viewportBorder = null
            isOpaque = false
            viewport.isOpaque = false
            preferredSize = Dimension(JBUI.scale(510), height)
        })
    }
}
