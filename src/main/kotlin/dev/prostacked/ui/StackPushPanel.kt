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
    val commands = DialogCommandText()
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
        stackDisplayRows(details.stack, details, details.branch).dropLast(1).forEachIndexed { index, row ->
            val detail = requireNotNull(row.details)
            val layer = detail.layer
            val checkbox = if (canSetStackReadiness(layer)) JCheckBox("Ready for review", layer.pr != null && detail.draft == false).apply {
                isOpaque = false; cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
                isEnabled = layer.pr == null || detail.draft != null
                accessibleContext.accessibleName = "Ready for review: ${layer.branch}"
                addActionListener { refreshCommands() }
            }.also { readyControls[layer.branch] = it } else null
            layers.add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                isOpaque = false; preferredSize = JBUI.size(500, 80)
                add(node(first = index == 0, last = false, badge = row.badge), BorderLayout.WEST)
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
                                    setState(when { !canSetStackReadiness(layer) -> layer.state; layer.pr == null -> "new PR"; detail.draft == true -> "draft"; detail.draft == null -> "unknown"; else -> row.badge }, UIManager.getFont("Label.font"))
                                    toolTipText = row.downstackBlocker ?: when (row.badge) {
                                        "not ready" -> detail.mergeBlocker()
                                        "unstable" -> UNSTABLE_HINT
                                        else -> null
                                    }
                                })
                            }, BorderLayout.EAST)
                        })
                        checkbox?.let { add(it, BorderLayout.EAST) }
                    }, BorderLayout.NORTH)
                    add(JBLabel(layer.title.ifBlank { if (layer.pr == null) "A new draft PR will be created" else "Pull request #${layer.pr}" }).apply {
                        foreground = UIUtil.getContextHelpForeground(); font = font.deriveFont(font.size2D - 1)
                        putClientProperty("html.disable", true); toolTipText = layer.title
                    })
                    add(JBLabel(detail.counts?.text() ?: "File and commit counts unavailable").apply {
                        foreground = UIUtil.getContextHelpForeground(); font = font.deriveFont(font.size2D - 1)
                    }, BorderLayout.SOUTH)
                })
            })
        }
        layers.add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false; preferredSize = JBUI.size(500, 30)
            add(node(first = details.layers.isEmpty(), last = true, badge = "base"), BorderLayout.WEST)
            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(3))).apply {
                isOpaque = false; add(JBLabel(details.stack.base)); add(PullRequestStateBadge().apply { setState("base", UIManager.getFont("Label.font")) })
            })
        })
        add(JBScrollPane(layers).apply {
            border = JBUI.Borders.empty(); viewport.isOpaque = false; isOpaque = false
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            preferredSize = JBUI.size(510, (details.layers.size * 80 + 30).coerceAtMost(330))
        })
        add(JPanel(BorderLayout(0, JBUI.scale(5))).apply {
            isOpaque = false
            validationError()?.let { add(JBLabel(it).apply { foreground = JBColor.RED }, BorderLayout.NORTH) }
            add(commandPreview(commands))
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
    private fun node(first: Boolean, last: Boolean, badge: String) = object : JComponent() {
        init { preferredSize = JBUI.size(16, 1) }
        override fun paintComponent(g: Graphics) {
            val copy = g.create() as Graphics2D
            copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val x = JBUI.scale(7); val y = JBUI.scale(13); val radius = JBUI.scale(4)
            copy.color = JBColor(0x94999F, 0x60666D)
            if (!first) copy.drawLine(x, 0, x, y)
            if (!last) copy.drawLine(x, y, x, height)
            copy.color = stackNodeColor(badge)
            if (last) copy.fillRect(x - radius, y - radius, radius * 2, radius * 2)
            else copy.fillOval(x - radius, y - radius, radius * 2, radius * 2)
            copy.dispose()
        }
    }
}
