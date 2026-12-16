package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.*
import com.intellij.openapi.ui.popup.util.BaseListPopupStep
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBLabel
import com.intellij.ui.popup.AbstractPopup
import com.intellij.ui.popup.list.SelectablePanel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.CreationCommit
import java.awt.*
import javax.swing.*

internal fun commitsNewestFirst(commits: List<CreationCommit>) = commits.sortedByDescending {
    runCatching { java.time.OffsetDateTime.parse(it.authoredAt).toInstant() }.getOrDefault(java.time.Instant.MIN)
}

internal data class CommitChoice(val commit: CreationCommit?)

internal fun CreationCommit.byline() =
    listOf(author, ReviewCommentCard.timestamp(authoredAt)).filter { it.isNotBlank() }.joinToString(", ")

internal class CommitPopupStep(commits: List<CreationCommit>, selectedSha: String?,
                               private val choose: (CreationCommit?) -> Unit) :
    BaseListPopupStep<CommitChoice>(null, listOf(CommitChoice(null)) + commitsNewestFirst(commits).map(::CommitChoice)) {
    init { defaultOptionIndex = values.indexOfFirst { it.commit?.sha == selectedSha }.coerceAtLeast(0) }

    override fun isSpeedSearchEnabled() = true
    override fun getTextFor(value: CommitChoice) = value.commit?.subject ?: "All commits (${values.size - 1})"
    override fun getIndexedString(value: CommitChoice) =
        value.commit?.run { "$subject $author $sha" } ?: getTextFor(value)

    override fun onChosen(selectedValue: CommitChoice, finalChoice: Boolean): PopupStep<*>? =
        doFinalStep { choose(selectedValue.commit) }

    fun show(project: Project, anchor: JComponent): JBPopup =
        JBPopupFactory.getInstance().createListPopup(project, this) { renderer() }.apply {
            (this as AbstractPopup).apply {
                setSpeedSearchAlwaysShown()
                setSpeedSearchEmptyText("Search commits")
            }
            setRequestFocus(true)
            Disposer.register(project, this)
            showUnderneathOf(anchor)
        }

    // The platform handles search, hover and keyboard navigation. Only the two-line row is custom.
    fun renderer() = ListCellRenderer<CommitChoice> { list, choice, index, active, _ ->
        val commit = choice.commit
        val color = if (active) list.selectionForeground else list.foreground
        val row = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            isOpaque = false
            border = JBUI.Borders.empty(4, 14)
            add(JBLabel(if (choice == values[defaultOptionIndex]) AllIcons.Actions.Checked else null).apply {
                preferredSize = JBUI.size(16, 16)
            }, BorderLayout.WEST)
            add(JPanel(BorderLayout(0, JBUI.scale(3))).apply {
                isOpaque = false
                add(JBLabel(getTextFor(choice)).apply {
                    putClientProperty("html.disable", true)
                    foreground = color
                }, BorderLayout.NORTH)
                if (commit != null) add(JBLabel(commit.byline()).apply {
                    putClientProperty("html.disable", true)
                    foreground = if (active) color else UIUtil.getContextHelpForeground()
                })
            })
        }
        val item = SelectablePanel.wrap(row).apply {
            background = list.background
            selectionColor = if (active) list.selectionBackground else null
            selectionInsets = JBUI.insets(0, 8)
            selectionArc = JBUI.scale(8)
            preferredWidth = JBUI.scale(490)
        }
        if (index == 1 && list.model.getElementAt(0).commit == null) JPanel(BorderLayout()).apply {
            background = list.background
            add(JSeparator(), BorderLayout.NORTH)
            add(item)
        } else item
    }
}

/** Keep the arrow next to the base; leave spare width after the head instead of between branches. */
internal class CreationBranchRow(private val base: JComponent, private val head: JComponent) : JPanel(null) {
    internal val arrow = JBLabel("←")
    init { isOpaque = false; add(base); add(arrow); add(head) }
    override fun getPreferredSize() = Dimension(base.preferredSize.width + head.preferredSize.width + arrow.preferredSize.width + JBUI.scale(16),
        maxOf(base.preferredSize.height, head.preferredSize.height, arrow.preferredSize.height, JBUI.scale(24)))
    override fun getMinimumSize() = JBUI.size(80, 24)
    override fun doLayout() {
        val gap = JBUI.scale(8)
        val arrowWidth = arrow.preferredSize.width
        val available = (width - arrowWidth - gap * 2).coerceAtLeast(0)
        val baseWidth = minOf(base.preferredSize.width, (available * 0.45).toInt())
        val headWidth = minOf(head.preferredSize.width, available - baseWidth)
        fun place(component: JComponent, x: Int, w: Int) {
            val h = minOf(height, component.preferredSize.height)
            component.setBounds(x, height / 2 - h / 2, w, h)
        }
        place(base, 0, baseWidth); place(arrow, baseWidth + gap, arrowWidth); place(head, baseWidth + gap * 2 + arrowWidth, headWidth)
    }
}
