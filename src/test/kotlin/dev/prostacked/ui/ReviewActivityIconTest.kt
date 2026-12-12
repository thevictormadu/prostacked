package dev.prostacked.ui

import com.intellij.icons.AllIcons
import dev.prostacked.core.PullRequestTimeline
import dev.prostacked.core.objectOf
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class ReviewActivityIconTest {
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
