package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import java.awt.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.swing.*

/** A fixed trailing column keeps status and discussion count visible even for long titles. */
internal class PullRequestCellRenderer(private val worktree: (PullRequest) -> String? = { null }) : JPanel(BorderLayout(0, JBUI.scale(3))), ListCellRenderer<PullRequest> {
    private val title = JBLabel().apply { putClientProperty("html.disable", true) }
    private val metadata = JBLabel().apply { putClientProperty("html.disable", true) }
    private val author = JBLabel().apply { putClientProperty("html.disable", true) }
    private val readiness = JBLabel()
    private val badge = PullRequestStateBadge()
    private val comments = JBLabel().apply { icon = AllIcons.General.Balloon; iconTextGap = JBUI.scale(4) }
    private val top = JPanel(BorderLayout(JBUI.scale(10), 0)).apply { isOpaque = false }
    private val trailing = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(7), 0)).apply { isOpaque = false }
    init {
        border = JBUI.Borders.empty(7, 8)
        trailing.add(readiness); trailing.add(badge); trailing.add(comments)
        top.add(title); top.add(trailing, BorderLayout.EAST)
        add(top, BorderLayout.NORTH)
        add(JPanel(BorderLayout(JBUI.scale(5), 0)).apply {
            isOpaque = false
            add(metadata, BorderLayout.WEST)
            add(author)
        }, BorderLayout.SOUTH)
    }
    override fun getListCellRendererComponent(list: JList<out PullRequest>, pr: PullRequest, index: Int, selected: Boolean, focus: Boolean): Component {
        background = if (selected) list.selectionBackground else list.background
        val foreground = if (selected) list.selectionForeground else list.foreground
        title.font = list.font.deriveFont(Font.PLAIN)
        title.foreground = foreground
        title.text = pr.title
        title.toolTipText = "#${pr.number} · ${pr.title}"
        metadata.toolTipText = "Branches · ${pr.head} → ${pr.base}"
        val date = pr.createdAt?.takeIf(String::isNotBlank)?.let {
            runCatching { LocalDate.parse(it.take(10)).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)) }.getOrNull()
        }
        metadata.text = "#${pr.number} · ${date?.let { "created $it ·" }.orEmpty()}".trimEnd()
        author.icon = githubAvatar(pr.author, pr.avatarUrl, list)
        author.text = pr.author + worktree(pr)?.let { " · $it" }.orEmpty()
        metadata.font = list.font.deriveFont(list.font.size2D - 1)
        metadata.foreground = if (selected) foreground else JBColor.namedColor("Label.infoForeground", JBColor(0x73767C, 0x8B8D98))
        author.font = metadata.font
        author.foreground = metadata.foreground
        author.toolTipText = metadata.toolTipText
        comments.font = list.font.deriveFont(list.font.size2D - 1)
        comments.foreground = foreground
        comments.text = pr.commentCount?.toString() ?: "—"
        comments.toolTipText = pr.commentCount?.let { if (it == 1) "1 comment" else "$it comments" } ?: "Comment count unavailable"
        val indicator = pr.indicator()
        readiness.isVisible = indicator != null
        readiness.icon = indicator?.kind
        readiness.toolTipText = indicator?.explanation
        badge.setState(if (pr.state == "open" && pr.draft) "draft" else pr.state, list.font)
        val count = pr.commentCount?.let { "$it total PR comments (discussion and inline review comments)" } ?: "comment count unavailable"
        // In a JPanel subclass, Kotlin's property resolves to the nullable protected field.
        // Call the getter explicitly so Swing creates the accessibility context on first paint.
        getAccessibleContext().accessibleName = listOfNotNull(pr.title, metadata.text, author.text, badge.text, indicator?.explanation, count).joinToString(", ")
        return this
    }
}

// List renderers are painted offscreen. Lay out the hovered row to hit-test its nested labels.
internal fun JList<PullRequest>.pullRequestToolTip(point: Point): String? {
    val index = locationToIndex(point)
    if (index < 0) return null
    val bounds = getCellBounds(index, index)?.takeIf { it.contains(point) } ?: return null
    val row = cellRenderer.getListCellRendererComponent(this, model.getElementAt(index), index, isSelectedIndex(index), false)
    row.setSize(bounds.size)
    var target = row
    var x = point.x - bounds.x
    var y = point.y - bounds.y
    while (target is Container) {
        target.doLayout()
        val child = target.getComponentAt(x, y) ?: break
        if (child === target) break
        x -= child.x
        y -= child.y
        target = child
    }
    return (target as? JComponent)?.toolTipText
}
