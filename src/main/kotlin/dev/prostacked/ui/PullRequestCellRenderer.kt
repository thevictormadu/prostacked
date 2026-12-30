package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import java.awt.*
import com.intellij.util.text.DateFormatUtil
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.swing.*

/** A fixed trailing column keeps status and discussion count visible even for long titles. */
internal class PullRequestCellRenderer(private val worktree: (PullRequest) -> String? = { null },
                                       private val current: (PullRequest) -> Boolean = { false }) : JPanel(BorderLayout(0, JBUI.scale(3))), ListCellRenderer<PullRequest> {
    private val title = JBLabel().apply { putClientProperty("html.disable", true) }
    private val metadata = JBLabel().apply { putClientProperty("html.disable", true) }
    private val author = JBLabel().apply { putClientProperty("html.disable", true) }
    private val readiness = JBLabel().apply { horizontalAlignment = SwingConstants.CENTER }
    private val badge = PullRequestStateBadge()
    private val comments = JBLabel().apply { iconTextGap = JBUI.scale(4) }
    private val currentLabel = currentBranchLabel(JBFont.label(), ProStackedColors.mutedText)
    private val top = JPanel(BorderLayout(JBUI.scale(10), 0)).apply { isOpaque = false }
    private val trailing = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(7), 0)).apply { isOpaque = false }
    init {
        border = JBUI.Borders.empty(7, 8)
        // Readiness and comments keep fixed slots so they line up whether or not a row has a badge, icon or comments.
        trailing.add(badge); trailing.add(readiness); trailing.add(comments)
        top.add(title); top.add(trailing, BorderLayout.EAST)
        add(top, BorderLayout.NORTH)
        add(JPanel(BorderLayout(JBUI.scale(5), 0)).apply {
            isOpaque = false
            add(metadata, BorderLayout.WEST)
            add(author)
            add(currentLabel, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
    }
    override fun getListCellRendererComponent(list: JList<out PullRequest>, pr: PullRequest, index: Int, selected: Boolean, focus: Boolean): Component {
        background = list.rowBackground(index, selected)
        val foreground = if (selected) list.selectionForeground else list.foreground
        title.font = JBFont.create(list.font, false).asPlain()
        title.foreground = foreground
        title.text = pr.title
        title.toolTipText = "#${pr.number} · ${pr.title}"
        val created = createdMillis(pr.createdAt)
        metadata.toolTipText = listOfNotNull(created?.let { "Created ${exactDate(it)}" }, "Branches · ${pr.head} → ${pr.base}").joinToString(" · ")
        metadata.text = "#${pr.number} · ${created?.let { "created ${relativeDate(it)} ·" }.orEmpty()}".trimEnd()
        author.icon = githubAvatar(pr.author, pr.avatarUrl, list)
        author.text = pr.author + worktree(pr)?.let { " · $it" }.orEmpty()
        metadata.font = JBFont.create(list.font, false).lessOn(1f)
        metadata.foreground = if (selected) foreground else ProStackedColors.mutedText
        author.font = metadata.font
        author.foreground = metadata.foreground
        author.toolTipText = metadata.toolTipText
        currentLabel.isVisible = current(pr)
        currentLabel.font = metadata.font
        currentLabel.foreground = metadata.foreground
        comments.font = metadata.font
        comments.foreground = foreground
        val count = pr.commentCount
        comments.icon = if (count == 0) null else AllIcons.General.Balloon
        comments.text = if (count == 0) "" else count?.toString() ?: "—"
        comments.toolTipText = count?.let { if (it == 0) null else if (it == 1) "1 comment" else "$it comments" } ?: "Comment count unavailable"
        comments.preferredSize = Dimension(AllIcons.General.Balloon.iconWidth + comments.iconTextGap + comments.getFontMetrics(comments.font).stringWidth("999"),
            comments.getFontMetrics(comments.font).height)
        val indicator = pr.indicator()
        readiness.icon = indicator?.kind
        readiness.toolTipText = indicator?.explanation
        readiness.preferredSize = JBUI.size(16, 16)
        badge.setPullRequest(pr, list.font)
        // Every row in an inbox is open by default, so only unusual states earn a badge.
        badge.isVisible = pr.displayState() != "open"
        val countText = pr.commentCount?.let { "$it total PR comments (discussion and inline review comments)" } ?: "comment count unavailable"
        // In a JPanel subclass, Kotlin's property resolves to the nullable protected field.
        // Call the getter explicitly so Swing creates the accessibility context on first paint.
        getAccessibleContext().accessibleName = listOfNotNull(pr.title, metadata.text, author.text, "current branch".takeIf { currentLabel.isVisible }, badge.text, indicator?.explanation, countText).joinToString(", ")
        return this
    }
}

internal fun createdMillis(value: String?): Long? = value?.takeIf(String::isNotBlank)?.let {
    runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDate.parse(it.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
}

/** Relative wording like the IDE's VCS log ("3 days ago"); the exact date stays in the tooltip. */
internal fun relativeDate(millis: Long, now: Long = System.currentTimeMillis()): String =
    DateFormatUtil.formatBetweenDates(millis, now)

/** Relative date for GitHub timestamps (also date-only values); unparseable input is shown as-is. */
internal fun friendlyDate(value: String?): String = createdMillis(value)?.let { relativeDate(it) } ?: value.orEmpty()

internal fun exactDate(millis: Long): String = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
    .format(Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()))

internal fun JList<PullRequest>.pullRequestToolTip(point: Point): String? = rendererToolTip(point)

// List renderers are painted offscreen. Lay out the hovered row to hit-test its nested labels.
// With inherit, the nearest enclosing tooltip answers for undecorated children.
internal fun <T> JList<T>.rendererToolTip(point: Point, inherit: Boolean = false): String? {
    val index = locationToIndex(point)
    if (index < 0) return null
    val bounds = getCellBounds(index, index)?.takeIf { it.contains(point) } ?: return null
    val row = cellRenderer.getListCellRendererComponent(this, model.getElementAt(index), index, isSelectedIndex(index), false)
    row.setSize(bounds.size)
    var target = row
    var inherited = (row as? JComponent)?.toolTipText
    var x = point.x - bounds.x
    var y = point.y - bounds.y
    while (target is Container) {
        target.doLayout()
        // Shared renderers keep stale bounds on hidden children, so only visible ones can be hovered.
        val child = target.components.firstOrNull { it.isVisible && it.bounds.contains(x, y) } ?: break
        x -= child.x
        y -= child.y
        target = child
        (child as? JComponent)?.toolTipText?.let { inherited = it }
    }
    return if (inherit) inherited else (target as? JComponent)?.toolTipText
}
