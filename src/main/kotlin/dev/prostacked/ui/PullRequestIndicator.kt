package dev.prostacked.ui

import dev.prostacked.core.hasConflicts
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PullRequest
import dev.prostacked.core.mergeBlockedReason
import dev.prostacked.core.optionalCheckMessage
import java.awt.*
import java.awt.geom.Path2D
import javax.swing.Icon

internal data class PullIndicator(val kind: MergeIndicator, val explanation: String)

internal fun PullRequest.indicator(): PullIndicator? {
    if (state != "open") return null
    if (displayState() == "unstable") return PullIndicator(MergeIndicator.READY, UNSTABLE_HINT)
    if (onlyOptionalCheckIssues && mergeBlockedReason() == null)
        return PullIndicator(MergeIndicator.READY, "Ready to merge · ${checksStatus.optionalCheckMessage()}")
    val problems = buildList {
        if (hasConflicts) add("Merge conflicts with $base")
        if (checksStatus in setOf("FAILURE", "ERROR")) add("Checks are failing")
        if (reviewDecision == "CHANGES_REQUESTED") add("Reviewers requested changes")
        if (mergeable == "behind") add("Branch is behind $base")
    }
    val waiting = buildList {
        if (checksStatus in setOf("PENDING", "EXPECTED")) add("Checks pending")
        if (reviewDecision == "REVIEW_REQUIRED") add("Required approval pending")
    }
    if (problems.isNotEmpty()) return PullIndicator(MergeIndicator.BLOCKED, (problems + waiting).joinToString(" · "))
    if (draft) return null
    if (waiting.isNotEmpty()) return PullIndicator(MergeIndicator.WAITING, waiting.joinToString(" · "))
    if (mergeable in setOf("blocked", "unstable", "has_hooks"))
        return PullIndicator(MergeIndicator.BLOCKED, requireNotNull(mergeBlockedReason()))
    if (mergeBlockedReason() == null) return PullIndicator(MergeIndicator.READY,
        if (reviewDecision == "APPROVED") "Approved · Ready to merge" else "Ready to merge")
    return null
}

// Match the small circular marks in the IDE while keeping the three shapes distinct.
internal enum class MergeIndicator : Icon {
    READY, BLOCKED, WAITING;
    override fun getIconWidth() = JBUI.scale(16)
    override fun getIconHeight() = iconWidth
    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val canvas = g.create() as Graphics2D
        try {
            canvas.translate(x, y)
            canvas.scale(iconWidth / 16.0, iconHeight / 16.0)
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            canvas.color = when (this) {
                READY -> JBColor(0x368346, 0x57965C)
                BLOCKED -> JBColor(0xDB3B4B, 0xDB5C5C)
                WAITING -> JBColor(0xA16909, 0xCCA458)
            }
            canvas.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            if (this == WAITING) {
                canvas.drawOval(2, 2, 12, 12)
                canvas.drawLine(8, 5, 8, 8)
                canvas.drawLine(8, 8, 10, 9)
                return
            }
            canvas.fillOval(1, 1, 14, 14)
            canvas.color = Color.WHITE
            if (this == READY) canvas.draw(Path2D.Double().apply {
                moveTo(4.5, 8.0); lineTo(7.0, 10.5); lineTo(11.5, 5.5)
            }) else {
                canvas.drawLine(8, 5, 8, 8)
                canvas.fillOval(7, 10, 2, 2)
            }
        } finally { canvas.dispose() }
    }
}
