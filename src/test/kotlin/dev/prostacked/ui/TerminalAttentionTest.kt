package dev.prostacked.ui

import org.junit.jupiter.api.Test
import kotlin.test.*

/** Sequences follow recorded Copilot 1.0.125 and Codex 0.177.4 sessions, sampled every 400 ms as in the terminal. */
class TerminalAttentionTest {
    private val attention = TerminalAttention()
    private var now = 0L
    private fun tick(text: String, title: String = ""): Boolean { now += 400; return attention.observe(now, text, title) }
    private fun work(ticks: Int) = repeat(ticks) { tick("Working ${"◉◎○●"[it % 4]} $now") }

    @Test fun `a quiet approval prompt is reported once and clears when work resumes`() {
        work(60)
        assertFalse(attention.waiting, "Long commands keep animating")
        val changes = (1..30).count { tick("Do you want to allow this access? 1. Yes") }
        assertEquals(1, changes); assertTrue(attention.waiting)
        work(3)
        assertFalse(attention.waiting)
    }
    @Test fun `short pauses and an empty terminal are not waiting`() {
        repeat(30) { tick("  \n ") }
        assertFalse(attention.waiting)
        repeat(5) { tick("Loading"); tick("Loading"); tick("Loading"); tick("Loading"); tick("step $it") }
        assertFalse(attention.waiting)
    }
    @Test fun `an occasional redraw does not end waiting`() {
        repeat(12) { tick("Done. ❯") }
        assertTrue(attention.waiting)
        repeat(5) { assertFalse(tick("Done. ❯ blink")); assertFalse(tick("Done. ❯")); repeat(8) { tick("Done. ❯") } }
        assertTrue(attention.waiting)
    }
    @Test fun `a title that asks for action is trusted at once`() {
        work(5)
        assertTrue(tick("Allow curl?", "[ ! ] Action Required | Request curl approval | app"))
        repeat(10) { assertFalse(tick("Allow curl? $it", "[ . ] Action Required | Request curl approval | app")) }
        repeat(3) { tick("Working $it", "⠸ Request curl approval | app") }
        assertFalse(attention.waiting)
    }
}
