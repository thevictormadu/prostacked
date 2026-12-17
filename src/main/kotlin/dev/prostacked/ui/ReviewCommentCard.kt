package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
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
    private var nestedReply = false
    private var accentColor: Color = JBColor.border()
    init {
        background = JBColor.lazy {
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
        setAccent(if (enabled) AI_ACCENT else PUBLISHED_ACCENT)
    }

    protected fun setDraftEmphasis(draft: ReviewDraft) {
        setAccent(if (draft.state == DraftState.PUBLISHED) PUBLISHED_ACCENT
            else if (draft.aiGenerated) AI_ACCENT else HUMAN_DRAFT_ACCENT)
    }

    fun setConversationEmphasis() = setAccent(PUBLISHED_ACCENT)

    fun setNestedReply(value: Boolean) {
        nestedReply = value
        setAccent(accentColor)
    }

    fun setThreadCommentStyle(reply: Boolean) {
        nestedReply = reply
        if (reply) setConversationEmphasis()
        else { border = JBUI.Borders.empty(); isOpaque = false }
    }

    private fun setAccent(color: Color) {
        accentColor = color
        val accent = if (nestedReply) JBColor.lazy {
            val surface = background
            fun mix(a: Int, b: Int) = (a * 0.55 + b * 0.45).toInt()
            Color(mix(color.red, surface.red), mix(color.green, surface.green), mix(color.blue, surface.blue))
        } else color
        border = BorderFactory.createCompoundBorder(
            JBUI.Borders.customLine(accent, 0, if (nestedReply) 2 else 3, 0, 0), JBUI.Borders.empty(10))
    }

    protected fun commentHeader(author: String, status: String?, aiGenerated: Boolean, metadata: String?,
                                actions: List<JComponent> = emptyList(), severity: CopilotSeverity? = null,
                                avatar: javax.swing.Icon? = null): JComponent {
        val identity = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            add(JBLabel(author).apply { icon = avatar; font = JBFont.label().asBold() })
            if (status != null) add(JBLabel(status).apply {
                isOpaque = true; background = ProStackedColors.neutralBackground; foreground = ProStackedColors.commentStatusForeground
                border = JBUI.Borders.empty(1, 5)
            })
            if (aiGenerated) add(JBLabel("AI-generated").apply {
                foreground = AI_TEXT
                font = JBFont.small()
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
                    font = JBFont.medium()
                    border = JBUI.Borders.emptyLeft(6)
                })
                severity?.let { add(copilotSeverityBadge(it), BorderLayout.EAST) }
            }, BorderLayout.SOUTH)
        }
    }

    companion object {
        val PUBLISHED_ACCENT = ProStackedColors.publishedAccent
        val AI_ACCENT = ProStackedColors.aiAccent
        val AI_TEXT = AI_ACCENT
        val HUMAN_DRAFT_ACCENT = ProStackedColors.humanDraftAccent
        val AI_ASSESSMENT_BACKGROUND = ProStackedColors.aiAssessmentBackground
        fun location(anchor: LineAnchor) = if (anchor.startLine == anchor.endLine) "line ${anchor.endLine}" else "lines ${anchor.startLine}–${anchor.endLine}"
        fun timestamp(value: String): String = runCatching {
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(value))
        }.getOrDefault(value)
    }
}

internal fun copilotSeverityBadge(severity: CopilotSeverity) = JBLabel(severity.label).apply {
    val colors = when (severity) {
        CopilotSeverity.HIGH -> ProStackedColors.failureBackground to ProStackedColors.severityHighForeground
        CopilotSeverity.MEDIUM -> ProStackedColors.severityMediumBackground to ProStackedColors.severityMediumForeground
        CopilotSeverity.LOW -> ProStackedColors.severityLowBackground to ProStackedColors.severityLowForeground
    }
    isOpaque = true; background = colors.first; foreground = colors.second
    border = JBUI.Borders.empty(1, 5)
    font = JBFont.medium()
    toolTipText = "GitHub Copilot severity: ${severity.label}. Reported by GitHub."
    getAccessibleContext().accessibleName = "GitHub Copilot severity: ${severity.label}"
}

/** Only a local draft with the same account and durable publication marker proves AI origin. */
internal fun hasKnownAiOrigin(comment: ReviewComment, drafts: List<ReviewDraft>): Boolean = drafts.any {
    it.aiGenerated && it.account == comment.author && it.marker in comment.body
}

/** Replies stay within their conversation surface rather than appearing as separate top-level comments. */
internal fun nestedReplyRow(content: JComponent) = JPanel(BorderLayout()).apply {
    isOpaque = false
    border = BorderFactory.createCompoundBorder(
        JBUI.Borders.empty(4, 16, 0, 0),
        BorderFactory.createCompoundBorder(
            JBUI.Borders.customLine(ProStackedColors.replySeparator, 1, 0, 0, 0),
            JBUI.Borders.emptyTop(10),
        ),
    )
    add(content)
}
