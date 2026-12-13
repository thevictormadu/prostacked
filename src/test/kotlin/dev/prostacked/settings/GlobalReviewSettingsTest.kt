package dev.prostacked.settings

import dev.prostacked.core.ReviewPreferences
import org.junit.jupiter.api.Test
import kotlin.test.*

class GlobalReviewSettingsTest {
    @Test fun `legacy preferences migrate once and later projects cannot overwrite them`() {
        val settings = ProStackedReviewSettings()
        val previous = ReviewPreferences(customInstructions = "Check public APIs")
        settings.migrate(emptyList())
        settings.migrate(listOf(ReviewPreferences(), previous))
        assertEquals(previous, settings.state)
        assertNotSame(previous, settings.state)
        settings.migrate(listOf(ReviewPreferences(customInstructions = "Another project")))
        assertEquals(previous, settings.state)
    }
    @Test fun `saved global defaults take precedence over legacy customization`() {
        val settings = ProStackedReviewSettings()
        settings.loadState(ReviewPreferences())
        settings.migrate(listOf(ReviewPreferences(customInstructions = "Old guidance")))
        assertEquals(ReviewPreferences(), settings.state)
    }
}
