package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.awt.event.ActionEvent
import javax.swing.SwingUtilities
import kotlin.test.*

class ReviewerPickerPanelTest {
    private val options = listOf(ReviewerOption("alex", "Alex Smith"), ReviewerOption("qa", "Quality Assurance", team = true),
        ReviewerOption("sam", "Sam", requested = true))

    @Test fun `one search matches user names logins and team names or qualified slugs`() {
        assertEquals(listOf(options[0]), filterReviewers(options, "acme", " @ALEX "))
        assertEquals(listOf(options[0]), filterReviewers(options, "acme", "smith"))
        assertEquals(listOf(options[1]), filterReviewers(options, "acme", "quality"))
        assertEquals(listOf(options[1]), filterReviewers(options, "acme", "acme/qa"))
        assertTrue(filterReviewers(options, "acme", "missing").isEmpty())
    }

    @Test fun `keyboard selection requests matching reviewer but does not resend existing requests`() {
        SwingUtilities.invokeAndWait {
            val chosen = mutableListOf<ReviewerOption>()
            val panel = ReviewerPickerPanel("acme", chosen::add, {})
            panel.loaded(Result.success(ReviewerDirectory(options)))
            panel.search.text = "quality"
            assertEquals(1, panel.list.model.size)
            panel.search.textEditor.actionMap.get("requestReviewer").actionPerformed(ActionEvent(panel.search, 0, ""))
            assertEquals(listOf(options[1]), chosen)
            panel.search.text = "sam"
            panel.search.textEditor.actionMap.get("requestReviewer").actionPerformed(ActionEvent(panel.search, 0, ""))
            assertEquals(1, chosen.size)
            panel.search.text = "missing"
            panel.search.textEditor.actionMap.get("requestReviewer").actionPerformed(ActionEvent(panel.search, 0, ""))
            assertEquals(1, chosen.size)
        }
    }
}
