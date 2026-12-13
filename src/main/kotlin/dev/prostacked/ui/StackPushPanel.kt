package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import java.awt.*
import javax.swing.*

/** Compact confirmation: current PR states stay visible while checkboxes describe the requested result. */
internal class StackPushPanel(private val repo: Repository, private val details: StackDetails) : JPanel(BorderLayout(0, JBUI.scale(12))) {
    val readyControls = linkedMapOf<String, JCheckBox>()
    val allReady = ActionLink("All ready").apply { addActionListener { selectAll(true) } }
    val allDrafts = ActionLink("All drafts").apply { addActionListener { selectAll(false) } }
    val commands = JTextArea().apply {
        isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = false
        font = Font(Font.MONOSPACED, Font.PLAIN, 11); foreground = UIUtil.getContextHelpForeground()
        border = JBUI.Borders.empty(2, 0); cursor = Cursor.getPredefinedCursor(Cursor.TEXT_CURSOR)
    }
    val readiness get() = readyControls.mapValues { it.value.isSelected }
    init {
        border = JBUI.Borders.empty(4)
        val intro = JTextArea("Checkout: ${details.branch} · Remote: ${repo.remote} (${repo.slug})\nEvery active layer is pushed and missing pull requests are created.\nChecked PRs will be ready for review; unchecked PRs will be drafts.").apply {
            isEditable = false; isOpaque = false; lineWrap = true; wrapStyleWord = true
            font = UIManager.getFont("Label.font"); rows = 4
        }
        add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            isOpaque = false; add(intro)
            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(10), 0)).apply {
                isOpaque = false; add(allReady); add(allDrafts)
            }, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        val layers = JPanel(VerticalLayout(0)).apply { isOpaque = false }
        details.layers.asReversed().forEachIndexed { index, detail ->
            val layer = detail.layer
            val checkbox = if (canSetStackReadiness(layer)) JCheckBox("Ready for review", layer.pr != null && detail.draft == false).apply {
                isOpaque = false; cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                isEnabled = layer.pr == null || detail.draft != null
                accessibleContext.accessibleName = "Ready for review: ${layer.branch}"
                addActionListener { refreshCommands() }
            }.also { readyControls[layer.branch] = it } else null
            layers.add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                isOpaque = false; preferredSize = JBUI.size(500, 60)
                add(node(first = index == 0, last = false, ready = layer.state == "open" && detail.draft == false), BorderLayout.WEST)
                add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
                    isOpaque = false; border = JBUI.Borders.empty(5, 0, 6, 0)
                    add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                        isOpaque = false
                        add(JPanel(BorderLayout(JBUI.scale(5), 0)).apply {
                            isOpaque = false
                            add(JBLabel(layer.branch).apply { font = font.deriveFont(Font.BOLD); putClientProperty("html.disable", true); toolTipText = layer.branch })
                            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
                                isOpaque = false
                                layer.pr?.let { add(JBLabel("#$it").apply { foreground = UIUtil.getContextHelpForeground() }) }
                                add(PullRequestStateBadge().apply {
                                    setState(when { !canSetStackReadiness(layer) -> layer.state; layer.pr == null -> "new PR"; detail.draft == true -> "draft"; detail.draft == null -> "unknown"; else -> "open" }, UIManager.getFont("Label.font"))
                                    if (layer.pr != null && detail.draft == false && canSetStackReadiness(layer)) text = "READY"
                                })
                            }, BorderLayout.EAST)
                        })
                        checkbox?.let { add(it, BorderLayout.EAST) }
                    }, BorderLayout.NORTH)
                    add(JBLabel(layer.title.ifBlank { if (layer.pr == null) "A new draft PR will be created" else "Pull request #${layer.pr}" }).apply {
                        foreground = UIUtil.getContextHelpForeground(); font = font.deriveFont(font.size2D - 1)
                        putClientProperty("html.disable", true); toolTipText = layer.title
                    })
                })
            })
        }
        layers.add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false; preferredSize = JBUI.size(500, 30)
            add(node(first = details.layers.isEmpty(), last = true, ready = false), BorderLayout.WEST)
            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(3))).apply {
                isOpaque = false; add(JBLabel(details.stack.base)); add(PullRequestStateBadge().apply { setState("base", UIManager.getFont("Label.font")) })
            })
        })
        add(JBScrollPane(layers).apply {
            border = JBUI.Borders.empty(); viewport.isOpaque = false; isOpaque = false
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            preferredSize = JBUI.size(510, (details.layers.size * 60 + 30).coerceAtMost(330))
        })
        add(JPanel(BorderLayout(0, JBUI.scale(5))).apply {
            isOpaque = false
            validationError()?.let { add(JBLabel(it).apply { foreground = JBColor.RED }, BorderLayout.NORTH) }
            add(JBScrollPane(commands).apply {
                isOpaque = false; viewport.isOpaque = false; border = JBUI.Borders.empty()
                horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
                preferredSize = JBUI.size(510, 70)
            })
        }, BorderLayout.SOUTH)
        refreshCommands()
    }
    fun validationError(): String? = when {
        readyControls.isEmpty() -> "There are no active layers to push."
        readyControls.values.any { !it.isEnabled } -> "PR status is unavailable. Refresh the stack and try again."
        else -> null
    }
    fun selectAll(ready: Boolean) { readyControls.values.filter { it.isEnabled }.forEach { it.isSelected = ready }; refreshCommands() }
    private fun refreshCommands() {
        commands.text = buildList {
            add(displayStackCommand(stackSubmitCommand(repo.remote)))
            details.layers.forEach { detail ->
                val ready = readyControls[detail.layer.branch]?.isSelected ?: return@forEach
                val number = detail.layer.pr
                if (number == null && ready) add("# Then mark ${detail.layer.branch} ready using its new PR number")
                else if (number != null && detail.draft != null && detail.draft == ready)
                    add(displayStackCommand(stackReadyCommand(repo.slug, number, ready)))
            }
        }.joinToString("\n")
        commands.caretPosition = 0
    }
    private fun node(first: Boolean, last: Boolean, ready: Boolean) = object : JComponent() {
        init { preferredSize = JBUI.size(16, 1) }
        override fun paintComponent(g: Graphics) {
            val copy = g.create() as Graphics2D
            copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val x = JBUI.scale(7); val y = JBUI.scale(13); val radius = JBUI.scale(4)
            copy.color = JBColor(0x94999F, 0x60666D)
            if (!first) copy.drawLine(x, 0, x, y)
            if (!last) copy.drawLine(x, y, x, height)
            copy.color = if (ready) JBColor(0x267A43, 0x59B865) else JBColor(0x73767C, 0x9AA0A8)
            if (last) copy.fillRect(x - radius, y - radius, radius * 2, radius * 2)
            else copy.fillOval(x - radius, y - radius, radius * 2, radius * 2)
            copy.dispose()
        }
    }
}
