package dev.prostacked.ui

/**
 * Estimates whether an AI CLI is waiting for the user. Codex says so in the terminal title. Otherwise, CLIs animate
 * their screen continuously while they work, even during long commands, so an unchanged screen means it's the user's turn.
 */
internal class TerminalAttention(private val quietMillis: Long = 4_000) {
    var waiting = false
        private set
    private var last: String? = null
    private var changedAt = 0L
    private var activeTicks = 0

    /** Call at a steady rate with the visible text; returns true when [waiting] changed. */
    fun observe(now: Long, text: String, title: String): Boolean {
        val before = waiting
        val screen = text.trim()
        val changed = last != null && screen != last
        if (last == null || changed) changedAt = now
        last = screen
        // Idle screens still blink or redraw now and then, so only steady changes count as work.
        activeTicks = if (changed) activeTicks + 1 else 0
        waiting = when {
            title.contains("Action Required", ignoreCase = true) -> true
            screen.isEmpty() -> false
            waiting -> activeTicks < 3
            else -> now - changedAt >= quietMillis
        }
        return waiting != before
    }
}
