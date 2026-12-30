package dev.prostacked.ui

import org.junit.jupiter.api.Test
import java.awt.Color
import javax.swing.SwingUtilities
import kotlin.test.*

class PaintedColorsTest {
    private var time = 0L
    private var repaints = 0
    private val batches = mutableListOf<Pair<Set<String>, (Map<String, Color?>?) -> Unit>>()
    private val colors = PaintedColors<String>({ keys, done -> batches.add(keys to done) }, { repaints++ }, { time })
    private fun ui(block: () -> Unit) { SwingUtilities.invokeAndWait(block); SwingUtilities.invokeAndWait {} }

    @Test fun `painting never waits and one lookup covers every row`() {
        ui { assertNull(colors.colorFor("a")); assertNull(colors.colorFor("b")); colors.colorFor("a") }
        assertEquals(setOf("a", "b"), batches.single().first)
        ui { colors.colorFor("a") }
        assertEquals(1, batches.size, "Repainting while a lookup runs doesn't start another")
        ui { batches[0].second(mapOf("a" to Color.RED)) }
        assertEquals(1, repaints)
        ui { assertEquals(Color.RED, colors.colorFor("a")); assertNull(colors.colorFor("b")) }
        assertEquals(1, batches.size, "Known colors, including none, are reused")
    }
    @Test fun `later paints pick up changes and only repaint for a difference`() {
        ui { colors.colorFor("a") }; ui { batches[0].second(mapOf("a" to Color.RED)) }
        time += PaintedColors.RECHECK_MILLIS
        ui { assertEquals(Color.RED, colors.colorFor("a"), "The old color stays while it is checked again") }
        ui { batches[1].second(mapOf("a" to Color.RED)) }
        assertEquals(1, repaints, "An unchanged color must not cause a repaint loop")
        time += PaintedColors.RECHECK_MILLIS
        ui { colors.colorFor("a") }; ui { batches[2].second(emptyMap()) }
        assertEquals(2, repaints)
        ui { assertNull(colors.colorFor("a"), "Turning file colors off clears them") }
    }
    @Test fun `a failed lookup keeps the color and does not retry at once`() {
        ui { colors.colorFor("a") }; ui { batches[0].second(mapOf("a" to Color.RED)) }
        time += PaintedColors.RECHECK_MILLIS
        ui { colors.colorFor("a") }; ui { batches[1].second(null) }
        ui { assertEquals(Color.RED, colors.colorFor("a")) }
        assertEquals(2, batches.size); assertEquals(1, repaints)
    }
    @Test fun `rows that appear during a lookup get their own`() {
        ui { colors.colorFor("a") }; ui { colors.colorFor("b") }
        assertEquals(1, batches.size)
        ui { batches[0].second(emptyMap()) }
        assertEquals(setOf("b"), batches[1].first)
    }
}
