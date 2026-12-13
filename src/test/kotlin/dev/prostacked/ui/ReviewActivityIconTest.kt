package dev.prostacked.ui

import com.intellij.icons.AllIcons
import dev.prostacked.core.PullRequestTimeline
import dev.prostacked.core.objectOf
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ReviewActivityIconTest {
    @Test fun `git events do not fall back to comment icons`() {
        val kinds = listOf("added_to_stack", "removed_from_stack", "head_ref_force_pushed", "base_ref_changed", "commented", "assigned", "unknown")
        val events = PullRequestTimeline.parse(kinds.map { objectOf("event" to it) })
        assertEquals(listOf(ProStackedIcons.Stack, ProStackedIcons.Stack, AllIcons.Actions.Upload, AllIcons.Vcs.Branch, AllIcons.General.Balloon,
            AllIcons.General.User, AllIcons.General.Information), events.map(::summaryActivityIcon))
    }

    @Test fun `review state determines icon and only approvals receive green checks`() {
        val states = listOf("APPROVED", "CHANGES_REQUESTED", "COMMENTED", "DISMISSED", "PENDING", "unknown")
        val events = PullRequestTimeline.parse(states.map { objectOf("event" to "reviewed", "state" to it) })
        val expected = listOf(AllIcons.General.InspectionsOK, AllIcons.General.Warning,
            AllIcons.Actions.Edit, AllIcons.Actions.Edit, AllIcons.Actions.Edit, AllIcons.Actions.Edit)
        assertEquals(expected, events.map(::summaryActivityIcon))
        assertEquals(expected, events.map { summaryActivityIcon(it.copy(reviewState = null)) })
        // Structured state must win over stale display text.
        assertEquals(AllIcons.Actions.Edit, summaryActivityIcon(events.first().copy(reviewState = "dismissed")))
    }
}
