package dev.prostacked.ui

import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.CreationCommit
import java.awt.BorderLayout
import javax.swing.JPanel
import javax.swing.JTextArea

internal class CommitCaption : JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(5))) {
    private var commit: CreationCommit? = null
    private val summary = JBLabel().apply { putClientProperty("html.disable", true) }
    private val full = JTextArea().apply {
        isEditable = false
        isOpaque = false
        lineWrap = true
        wrapStyleWord = true
        border = null
        font = summary.font
        foreground = summary.foreground
    }
    private val author = JBLabel().apply {
        putClientProperty("html.disable", true)
        foreground = UIUtil.getContextHelpForeground()
    }
    private val toggle = ActionLink("Show details").apply {
        addActionListener { expand(!full.isVisible) }
    }

    init {
        isVisible = false
        border = JBUI.Borders.emptyTop(5)
        add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(JPanel(BorderLayout()).apply { add(summary, BorderLayout.NORTH); add(full) })
            add(JPanel(BorderLayout()).apply { add(toggle, BorderLayout.NORTH) }, BorderLayout.EAST)
        })
        add(author, BorderLayout.SOUTH)
    }

    fun display(value: CreationCommit?) {
        if (commit == value) return
        commit = value
        isVisible = value != null
        summary.text = value?.subject.orEmpty()
        full.text = summary.text
        author.text = value?.byline().orEmpty()
        expand(false)
    }

    private fun expand(expanded: Boolean) {
        summary.isVisible = !expanded
        // Measure wrapped text before the parent asks for its expanded height.
        if (expanded && summary.width > 0) full.setSize(summary.width, Short.MAX_VALUE.toInt())
        full.isVisible = expanded
        author.isVisible = expanded
        toggle.text = if (expanded) "Hide details" else "Show details"
        revalidate()
        repaint()
    }
}
