package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.ChangedFile
import java.awt.BorderLayout
import javax.swing.JPanel
import javax.swing.JProgressBar

internal data class FileReviewProgressState(val viewed: Int, val total: Int, val unknown: Int) {
    val percent: Int? get() = if (total == 0 || unknown > 0) null else viewed * 100 / total
    val caption: String get() = when {
        total == 0 -> "No changed files"
        unknown > 0 -> "Viewed status unavailable"
        viewed == total -> "All files viewed · 100%"
        else -> "$viewed of $total files viewed · $percent%"
    }
}

internal fun fileReviewProgress(files: List<ChangedFile>) = FileReviewProgressState(
    files.count { it.viewed == true }, files.size, files.count { it.viewed == null },
)

internal class FileReviewProgress : JPanel(BorderLayout(0, JBUI.scale(6))) {
    private val caption = JBLabel().apply {
        font = JBUI.Fonts.smallFont()
        foreground = UIUtil.getContextHelpForeground()
    }
    private val bar = JProgressBar(0, 100).apply {
        isStringPainted = false
        border = JBUI.Borders.empty()
        preferredSize = JBUI.size(100, 3)
        foreground = JBColor(0x8796A5, 0x7C8998)
        background = JBColor(0xE3E6E9, 0x35383D)
    }
    init {
        isOpaque = false
        border = JBUI.Borders.empty(2, 12, 12, 12)
        add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            add(JBLabel("Review progress").apply { foreground = UIUtil.getContextHelpForeground() }, BorderLayout.WEST)
            add(caption, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(bar, BorderLayout.SOUTH)
        toolTipText = "Viewed files across the entire PR. Viewing all files does not submit or complete a review."
    }
    fun update(files: List<ChangedFile>) {
        val progress = fileReviewProgress(files)
        caption.text = progress.caption
        bar.isVisible = progress.percent != null
        bar.value = progress.percent ?: 0
        bar.accessibleContext.accessibleName = progress.caption
    }
}
