package dev.prostacked.ui

import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import dev.prostacked.core.*
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.*

internal data class PublishedCommentEntry(
    val id: String, val author: String, val body: String, val location: String,
    val thread: ReviewThread? = null, val avatarUrl: String? = null,
) {
    val replyCount: Int get() = ((thread?.comments?.size ?: 1) - 1).coerceAtLeast(0)
    val outdated: Boolean get() = thread?.outdated == true
    /** File name and line keep the row readable; the full path is the row tooltip. */
    val shortLocation: String get() = thread?.let { "${it.path.substringAfterLast('/')}${it.line?.let { line -> ":$line" }.orEmpty()}" } ?: location
    val statuses: List<String> get() = listOfNotNull(
        "Outdated".takeIf { outdated }, "Resolved".takeIf { thread?.resolved == true })
}

internal fun publishedCommentEntries(snapshot: ReviewSnapshot): List<PublishedCommentEntry> = buildList {
    snapshot.threads.forEach { thread ->
        val comment = thread.comments.firstOrNull() ?: return@forEach
        add(PublishedCommentEntry("thread:${thread.id}", comment.author, comment.body,
            "${thread.path}${thread.line?.let { ":$it" }.orEmpty()}", thread, comment.avatarUrl))
    }
    snapshot.conversation.forEach { comment ->
        add(PublishedCommentEntry("discussion:${comment.id}", comment.author, comment.body, "Discussion", avatarUrl = comment.avatarUrl))
    }
    snapshot.activity.orEmpty().filter { it.kind == "reviewed" && it.body.isNotBlank() }.forEach { review ->
        add(PublishedCommentEntry("review:${review.id}", review.author, review.body, "Review summary", avatarUrl = review.avatarUrl))
    }
}

internal class PublishedCommentsPanel(private val navigate: (PublishedCommentEntry) -> Unit) : JPanel(BorderLayout()) {
    private val model = DefaultListModel<PublishedCommentEntry>()
    private val list = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        fixedCellWidth = 0
        setExpandableItemsEnabled(false)
        emptyText.text = "No published comments for this pull request"
        accessibleContext.accessibleName = "Published comments; click or press Enter to open a thread. Outdated comments cannot be opened."
        val row = CommentListRow()
        cellRenderer = ListCellRenderer { list, entry, _, selected, _ ->
            row.apply {
                val replies = if (entry.replyCount > 0) " · ${entry.replyCount} ${if (entry.replyCount == 1) "reply" else "replies"}" else ""
                update(list, entry.body, "${entry.author}$replies · ${entry.shortLocation}",
                    selected && !entry.outdated, entry.statuses, entry.outdated,
                    avatar = githubAvatar(entry.author, entry.avatarUrl, list))
                if (!entry.outdated && entry.thread != null) toolTipText = entry.location
            }
        }
    }
    init {
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openComment")
        list.actionMap.put("openComment", object : AbstractAction() {
            override fun actionPerformed(e: java.awt.event.ActionEvent) { list.selectedValue?.let(::open) }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                val index = list.locationToIndex(e.point)
                if (SwingUtilities.isLeftMouseButton(e) && e.clickCount == 1 && index >= 0 && list.getCellBounds(index, index).contains(e.point))
                    open(model.getElementAt(index))
            }
        })
        add(JBScrollPane(list).apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        })
    }
    private fun open(entry: PublishedCommentEntry) {
        if (!entry.outdated) navigate(entry)
    }
    fun update(snapshot: ReviewSnapshot) {
        val entries = publishedCommentEntries(snapshot)
        val selected = list.selectedValue?.id
        if (model.elements().toList() != entries) {
            model.clear(); entries.forEach(model::addElement)
            list.selectedIndex = entries.indexOfFirst { it.id == selected }
        }
    }
}
