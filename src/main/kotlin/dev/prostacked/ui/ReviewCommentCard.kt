package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.Color
import java.awt.FlowLayout
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.swing.*

/** Shared visual structure for private, AI-assisted, and published review comments. */
internal open class ReviewCommentCard(
    editorBackground: () -> Color = { UIManager.getColor("EditorPane.background") ?: JBColor.PanelBackground },
) : JPanel(BorderLayout(0, JBUI.scale(8))) {
    init {
        background = JBColor {
            val base = editorBackground()
            val dark = (base.red * 299 + base.green * 587 + base.blue * 114) < 128000
            val target = if (dark) 255 else 0
            fun lift(channel: Int) = (channel + (target - channel) * if (dark) 0.055 else 0.025).toInt()
            Color(lift(base.red), lift(base.green), lift(base.blue))
        }
        cursor = java.awt.Cursor.getDefaultCursor()
        setAiEmphasis(false)
    }

    protected fun setAiEmphasis(enabled: Boolean) {
        border = BorderFactory.createCompoundBorder(
            JBUI.Borders.customLine(if (enabled) AI_OUTLINE else JBColor.border()), JBUI.Borders.empty(10))
    }

    protected fun commentHeader(author: String, status: String?, aiGenerated: Boolean, metadata: String?,
                                actions: List<JComponent> = emptyList(), severity: CopilotSeverity? = null): JComponent {
        val identity = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(JBLabel(author).apply { font = font.deriveFont(java.awt.Font.BOLD) })
            if (status != null) add(JBLabel(status).apply {
                isOpaque = true; background = JBColor(0xECEDEF, 0x36383D); foreground = JBColor(0x60656D, 0xBDC0C7)
                border = JBUI.Borders.empty(1, 5)
            })
            if (aiGenerated) add(JBLabel("AI-generated").apply {
                foreground = AI_TEXT
                toolTipText = "Created with AI. Editing or publishing does not change its origin."
                getAccessibleContext().accessibleDescription = toolTipText
            })
        }
        return JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            isOpaque = false
            add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(identity)
                add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
                    isOpaque = false; actions.forEach(::add)
                }, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            if (!metadata.isNullOrBlank() || severity != null) add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(JBLabel(metadata.orEmpty()).apply {
                    foreground = JBColor.GRAY
                    font = font.deriveFont((font.size2D - 1).coerceAtLeast(10f))
                    border = JBUI.Borders.emptyLeft(6)
                })
                severity?.let { add(copilotSeverityBadge(it), BorderLayout.EAST) }
            }, BorderLayout.SOUTH)
        }
    }

    companion object {
        val AI_OUTLINE = JBColor(0xB78A35, 0xA98443)
        val AI_TEXT = JBColor(0x806016, 0xD7B66D)
        fun location(anchor: LineAnchor) = if (anchor.startLine == anchor.endLine) "line ${anchor.endLine}" else "lines ${anchor.startLine}–${anchor.endLine}"
        fun timestamp(value: String): String = runCatching {
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(value))
        }.getOrDefault(value)
    }
}

internal fun copilotSeverityBadge(severity: CopilotSeverity) = JBLabel(severity.label).apply {
    val colors = when (severity) {
        CopilotSeverity.HIGH -> JBColor(0xFBEAEA, 0x442F32) to JBColor(0xA6474E, 0xEEA0A6)
        CopilotSeverity.MEDIUM -> JBColor(0xFFF2CE, 0x514225) to JBColor(0x806016, 0xE8C46D)
        CopilotSeverity.LOW -> JBColor(0xE8F0FC, 0x293A50) to JBColor(0x2866A6, 0x8EB7F5)
    }
    isOpaque = true; background = colors.first; foreground = colors.second
    border = JBUI.Borders.empty(1, 5)
    font = font.deriveFont((font.size2D - 1).coerceAtLeast(10f))
    toolTipText = "GitHub Copilot severity: ${severity.label}. Reported by GitHub."
    getAccessibleContext().accessibleName = "GitHub Copilot severity: ${severity.label}"
}

/** Only a local draft with the same account and durable publication marker proves AI origin. */
internal fun hasKnownAiOrigin(comment: ReviewComment, drafts: List<ReviewDraft>): Boolean = drafts.any {
    it.aiGenerated && it.account == comment.author && it.marker in comment.body
}
