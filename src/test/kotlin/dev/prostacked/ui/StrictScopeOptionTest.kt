package dev.prostacked.ui

import dev.prostacked.core.reviewScopeInstruction
import dev.prostacked.settings.ReviewContextSettings
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities
import kotlin.test.*

class StrictScopeOptionTest {
    @Test fun `strict scope requires context and clearing context resets the choice`() {
        SwingUtilities.invokeAndWait {
            val option = StrictScopeOption()
            option.updateContext("  ", null)
            assertFalse(option.isEnabled)
            option.updateContext("Only change pricing", null)
            assertTrue(option.isEnabled); assertFalse(option.isSelected)
            option.doClick(); assertTrue(option.isSelected)
            option.updateContext("", "/tmp/spec.md")
            assertTrue(option.isEnabled); assertTrue(option.isSelected)
            option.updateContext("", null)
            assertFalse(option.isEnabled); assertFalse(option.isSelected)
            option.updateContext("New context", null)
            assertFalse(option.isSelected)
        }
    }

    @Test fun `scope enforcement is opt in and stored per PR`() {
        val settings = ReviewContextSettings()
        settings.setStrictScope("acme/app", 1, true)
        assertFalse(settings.strictScope("acme/app", 1))
        settings.setInstructions("acme/app", 1, "Pricing only")
        settings.setStrictScope("acme/app", 1, true)
        assertTrue(settings.strictScope("acme/app", 1))
        assertFalse(settings.strictScope("acme/app", 2))
        settings.setInstructions("acme/app", 1, "")
        assertFalse(settings.strictScope("acme/app", 1))
        for ((enabled, text, file) in listOf(Triple(false, "Scope", true), Triple(true, " ", false))) {
            assertContains(reviewScopeInstruction(enabled, text, file), "STRICT SCOPE REVIEW DISABLED")
        }
        assertContains(reviewScopeInstruction(true, "Scope", false), "STRICT SCOPE REVIEW ENABLED")
        assertContains(reviewScopeInstruction(true, "", true), "STRICT SCOPE REVIEW ENABLED")
    }
}
