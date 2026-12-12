package dev.prostacked.ui

import com.intellij.openapi.Disposable
import com.intellij.ui.JBColor
import dev.prostacked.core.*
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import javax.swing.Icon
import javax.swing.Timer

internal object AiReviewStyle {
    val purple = JBColor(0x7952B8, 0xB695F2)
    val commentDot = object : Icon {
        override fun getIconWidth() = com.intellij.util.ui.JBUI.scale(16)
        override fun getIconHeight() = com.intellij.util.ui.JBUI.scale(16)
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val graphics = g.create() as Graphics2D
            try {
                graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                graphics.color = purple
                val inset = com.intellij.util.ui.JBUI.scale(3)
                graphics.fillOval(x + inset, y + inset, iconWidth - inset * 2, iconHeight - inset * 2)
            } finally { graphics.dispose() }
        }
    }
}

/** One timer per toolbar, stopped on completion, failure, cancellation, or disposal. */
internal class AiReviewAnimation(private val baseIcon: Icon = ProStackedIcons.ReviewAi, private val repaint: () -> Unit) : Disposable {
    private var phase = 0.0
    private var disposed = false
    val icon = object : Icon {
        override fun getIconWidth() = baseIcon.iconWidth
        override fun getIconHeight() = baseIcon.iconHeight
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val copy = g.create() as Graphics2D
            try {
                copy.rotate(phase, x + iconWidth / 2.0, y + iconHeight / 2.0)
                baseIcon.paintIcon(c, copy, x, y)
            } finally { copy.dispose() }
        }
    }
    private val timer = Timer(40) { phase = (phase + Math.PI / 30) % (2 * Math.PI); repaint() }
    val isRunning get() = timer.isRunning
    fun update(running: Boolean) {
        if (disposed || running == timer.isRunning) return
        if (running) timer.start() else { timer.stop(); phase = 0.0 }
        repaint()
    }
    override fun dispose() { disposed = true; timer.stop(); phase = 0.0 }
}

/** Count visible AI comments, without double-counting a published local draft. */
internal fun aiCommentsByFile(snapshot: ReviewSnapshot, drafts: List<ReviewDraft>): Map<String, Int> {
    val paths = snapshot.files.map { it.path }.toSet()
    val counts = mutableMapOf<String, Int>()
    fun add(path: String) { if (path in paths) counts[path] = (counts[path] ?: 0) + 1 }
    val threads = snapshot.threads.filter { !it.outdated && it.line != null }
    threads.forEach { thread ->
        thread.comments.filter { it.isCopilotReview || hasKnownAiOrigin(it, drafts) }.forEach { add(thread.path) }
    }
    drafts.filter { it.pr == snapshot.pr.number && it.aiGenerated && needsLocalReviewCard(it, snapshot) }.forEach { draft ->
        when (draft.kind) {
            DraftKind.INLINE -> draft.anchor?.takeIf { it.commit == snapshot.pr.headSha }?.let { add(it.path) }
            DraftKind.REPLY -> threads.firstOrNull { it.id == draft.threadId }?.let { add(it.path) }
            else -> Unit
        }
    }
    return counts
}

/** Start in the same order as the changed-file tree and the diff's Previous/Next arrows. */
internal fun firstAiCommentFile(snapshot: ReviewSnapshot, drafts: List<ReviewDraft>): ChangedFile? {
    val paths = aiCommentsByFile(snapshot, drafts).keys
    return DiffFileNavigation(snapshot.files, null).files.firstOrNull { it.path in paths }
}
