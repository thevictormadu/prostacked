package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.Container
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.nio.file.Path
import javax.swing.*
import kotlin.test.*

class ReviewListsTest {
    private val snapshot = DemoData.snapshot(DemoData.state(Path.of("/tmp/demo")).pulls.first())
    private fun draft(ai: Boolean = false) = ReviewDraft(account = "me", repo = "demo/repo", pr = snapshot.pr.number,
        kind = DraftKind.INLINE, anchor = LineAnchor(snapshot.pr.headSha, snapshot.files.first().path, DiffSide.RIGHT, 1, 1),
        body = "Check this line", aiGenerated = ai)

    @Test fun `draft list separates navigation from inclusion and respects review eligibility`() {
        SwingUtilities.invokeAndWait {
            val human = draft(); val ai = draft(true)
            val stale = draft().copy(anchor = human.anchor!!.copy(commit = "old"))
            val sent = draft().copy(state = DraftState.PUBLISHED)
            val rows = currentDrafts(snapshot, listOf(human, ai, stale, sent, draft().copy(pr = -1)))
            assertEquals(3, rows.size)
            assertEquals(DraftState.NEEDS_RECHECK, rows.single { it.id == stale.id }.state)
            var progress = ReviewProgress()
            val opened = mutableListOf<ReviewDraft>()
            val panel = DraftQueuePanel(opened::add) { value, selected ->
                val choice = progress.choice(rows, snapshot.pr.headSha)
                progress = progress.remember(choice.copy(ids = if (selected) choice.ids + value.id else choice.ids - value.id), rows, snapshot.pr.headSha)
            }
            fun refresh() = panel.update(snapshot, rows, progress.choice(rows, snapshot.pr.headSha).ids, false)
            refresh()
            val list = descendants(panel).filterIsInstance<JList<ReviewDraft>>().single()
            list.setSize(600, 200)
            val aiIndex = rows.indexOfFirst { it.id == ai.id }
            val bounds = list.getCellBounds(aiIndex, aiIndex)
            fun click(x: Int) {
                val event = MouseEvent(list, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                    x, bounds.y + bounds.height / 2, 1, false, MouseEvent.BUTTON1)
                list.mouseListeners.forEach { it.mouseClicked(event) }
            }
            fun tooltip(x: Int) = list.getToolTipText(MouseEvent(list, MouseEvent.MOUSE_MOVED,
                System.currentTimeMillis(), 0, x, bounds.y + bounds.height / 2, 0, false))
            assertEquals("Include draft in review", tooltip(4))
            assertEquals(ai.anchor!!.path, tooltip(80), "The preview shows the full path, not the checkbox tooltip")
            val summary = descendants(panel).filterIsInstance<JLabel>().single { it.text.endsWith("included in review") }
            assertEquals("1 of 2 included in review", summary.text)
            val selectAll = descendants(panel).filterIsInstance<com.intellij.ui.components.ActionLink>().single()
            assertEquals("Select all", selectAll.text)
            assertFalse(ai.id in progress.choice(rows, snapshot.pr.headSha).ids)
            click(4)
            assertTrue(ai.id in progress.choice(rows, snapshot.pr.headSha).ids)
            assertTrue(opened.isEmpty(), "Checkbox clicks must not navigate")
            refresh()
            assertEquals("Exclude draft from review", tooltip(4))
            click(80)
            assertEquals(listOf(ai), opened)
            list.selectedIndex = aiIndex
            list.actionMap.get("includeDraft").actionPerformed(ActionEvent(list, 0, ""))
            assertFalse(ai.id in progress.choice(rows, snapshot.pr.headSha).ids)
            list.selectedIndex = rows.indexOfFirst { it.id == stale.id }
            list.actionMap.get("includeDraft").actionPerformed(ActionEvent(list, 0, ""))
            assertFalse(stale.id in progress.choice(rows, snapshot.pr.headSha).ids)
            assertTrue(descendants(panel).filterIsInstance<JButton>().all { it is com.intellij.ui.components.ActionLink }, "No separate draft action buttons")
            refresh(); selectAll.doClick(); refresh()
            assertTrue(listOf(human.id, ai.id).all { it in progress.choice(rows, snapshot.pr.headSha).ids })
            assertFalse(stale.id in progress.choice(rows, snapshot.pr.headSha).ids, "Drafts needing recheck stay excluded")
            assertEquals("Select none", selectAll.text)
            selectAll.doClick(); refresh()
            assertTrue(progress.choice(rows, snapshot.pr.headSha).ids.none { it in setOf(human.id, ai.id) })
            val file = human.anchor!!.path.substringAfterLast('/')
            assertEquals("$file:1", draftListDetails(human, snapshot))
            assertEquals("AI draft · $file:2–4 · base", draftListDetails(ai.copy(anchor = ai.anchor!!.copy(side = DiffSide.LEFT, startLine = 2, endLine = 4)), snapshot))
            assertEquals(listOf("Needs recheck"), draftStatuses(rows.single { it.id == stale.id }))
        }
    }

    @Test fun `published list groups replies under originals and retains discussion and review bodies`() {
        SwingUtilities.invokeAndWait {
            val thread = snapshot.threads.first()
            val reply = thread.comments.first().copy(id = 99999, body = "Reply")
            val activity = PullRequestActivity("review", "reviewed", "reviewer", "2026-12-13", "Reviewed", "Review body")
            val snap = snapshot.copy(threads = listOf(thread.copy(comments = thread.comments + reply)), activity = listOf(activity))
            val entries = publishedCommentEntries(snap)
            assertEquals(1 + snapshot.conversation.size + 1, entries.size)
            val replyEntry = entries.single { it.thread != null }
            assertEquals(thread.comments.first().body, replyEntry.body)
            assertEquals(thread.comments.size, replyEntry.replyCount)
            assertTrue(entries.none { it.body == "Reply" })
            assertEquals(thread.id, replyEntry.thread!!.id)
            assertEquals(thread.line, reviewCommentTarget(snap, replyEntry.thread)?.line)
            val opened = mutableListOf<PublishedCommentEntry>()
            val panel = PublishedCommentsPanel(opened::add)
            panel.update(snap)
            val list = descendants(panel).filterIsInstance<JList<PublishedCommentEntry>>().single()
            list.selectedIndex = entries.indexOf(replyEntry)
            list.actionMap.get("openComment").actionPerformed(ActionEvent(list, 0, ""))
            assertEquals(listOf(replyEntry), opened)
            assertNull(entries.last().thread, "Review summaries have no file location")
            assertEquals("${replyEntry.thread.path.substringAfterLast('/')}:${replyEntry.thread.line}", replyEntry.shortLocation)
            assertEquals("Review summary", entries.last().shortLocation)
        }
    }

    @Test fun `outdated threads remain visible with badges but mouse and keyboard cannot navigate`() {
        SwingUtilities.invokeAndWait {
            val original = snapshot.threads.first()
            val outdated = original.copy(outdated = true, resolved = true)
            val snap = snapshot.copy(threads = listOf(outdated), conversation = emptyList(), activity = emptyList())
            val entries = publishedCommentEntries(snap)
            assertEquals(1, entries.size)
            assertEquals(listOf("Outdated", "Resolved"), entries.single().statuses)
            val opened = mutableListOf<PublishedCommentEntry>()
            val panel = PublishedCommentsPanel(opened::add)
            panel.update(snap)
            val list = descendants(panel).filterIsInstance<JList<PublishedCommentEntry>>().single()
            list.setSize(500, 160)
            list.selectedIndex = 0
            list.actionMap.get("openComment").actionPerformed(ActionEvent(list, 0, ""))
            val bounds = list.getCellBounds(0, 0)
            val event = MouseEvent(list, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0,
                80, bounds.y + bounds.height / 2, 1, false, MouseEvent.BUTTON1)
            list.mouseListeners.forEach { it.mouseClicked(event) }
            assertTrue(opened.isEmpty())
            val rendered = list.cellRenderer.getListCellRendererComponent(list, entries.single(), 0, true, false) as JPanel
            assertEquals(list.background, rendered.background)
            val labels = descendants(rendered).filterIsInstance<JLabel>()
            assertTrue(labels.any { it.text == "Outdated" })
            assertTrue(labels.any { it.text == "Resolved" })
            assertEquals(labels.first().foreground, labels[1].foreground, "Outdated excerpt and metadata both use muted text")
            panel.update(snap.copy(threads = listOf(original.copy(outdated = false, resolved = true))))
            list.selectedIndex = 0
            list.actionMap.get("openComment").actionPerformed(ActionEvent(list, 0, ""))
            assertEquals(1, opened.size, "Resolved current threads remain navigable")
        }
    }

    @Test fun `back control uses plain text and invokes navigation`() {
        SwingUtilities.invokeAndWait {
            var navigated = false
            val back = backButton("Back to PR list") { navigated = true }
            assertFalse(back.isContentAreaFilled)
            assertFalse(back.isBorderPainted)
            assertEquals(UIManager.getColor("Label.foreground"), back.foreground)
            back.doClick()
            assertTrue(navigated)
        }
    }
    private fun descendants(parent: Container): List<java.awt.Component> = parent.components.flatMap {
        listOf(it) + if (it is Container) descendants(it) else emptyList()
    }
}
