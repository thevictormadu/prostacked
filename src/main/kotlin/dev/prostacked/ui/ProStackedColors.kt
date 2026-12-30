package dev.prostacked.ui

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.Color

/**
 * Semantic colours for the plugin. Platform theme keys are used where one fits; the remaining
 * `ProStacked.*` keys let theme authors override them. Each fallback matches the tuned default.
 */
internal object ProStackedColors {
    private fun named(key: String, light: Int, dark: Int) = JBColor.namedColor(key, JBColor(light, dark))

    val mutedText = named("Label.infoForeground", 0x73767C, 0x8B8D98)
    val secondaryText = named("Label.infoForeground", 0x63666C, 0xA8ABB2)
    val link: Color get() = JBUI.CurrentTheme.Link.Foreground.ENABLED
    val focusBorder = named("Component.focusColor", 0x3574F0, 0x3574F0)
    val componentBorder = named("Component.borderColor", 0xC8CCD1, 0x4B4E55)
    val editorPaneBackground = named("EditorPane.background", 0xF4F5F7, 0x1E1F22)
    val badgeBackground = named("Badge.background", 0xE7E8EB, 0x393B40)

    val successBackground = named("Banner.successBackground", 0xE6F4EA, 0x253A2D)
    val successForeground = named("Label.successForeground", 0x267A43, 0x83C795)
    val failureBackground = named("Banner.errorBackground", 0xFBEAEA, 0x442F32)
    val failureForeground = named("Label.errorForeground", 0xA6474E, 0xDA979C)
    val warningBackground = named("Banner.warningBackground", 0xFFF3D6, 0x433821)
    val warningForeground = named("Label.warningForeground", 0x8A5A12, 0xE5BA73)
    /** Solid, unlike the tinted status backgrounds: something is blocked until the user acts. */
    val actionNeededBackground = named("ProStacked.ActionNeeded.background", 0xFFC247, 0xD9921A)
    val actionNeededForeground = named("ProStacked.ActionNeeded.foreground", 0x1E1F22, 0x1E1F22)
    val neutralBackground = named("ProStacked.Status.neutralBackground", 0xECEDEF, 0x36383D)
    val neutralForeground = named("ProStacked.Status.neutralForeground", 0x6C7078, 0xA5A7AE)
    val notReadyBackground = named("ProStacked.Status.notReadyBackground", 0xF7EEDB, 0x423929)
    val notReadyForeground = named("ProStacked.Status.notReadyForeground", 0x866626, 0xC7AE77)
    val unstableBackground = named("ProStacked.Status.unstableBackground", 0xE7F3EF, 0x263B35)
    val unstableForeground = named("ProStacked.Status.unstableForeground", 0x36715D, 0x92BDAA)
    val blockedBackground = named("ProStacked.Status.blockedBackground", 0xF5F1CE, 0x403E22)
    val blockedForeground = named("ProStacked.Status.blockedForeground", 0x706312, 0xD4CA69)
    val mergedBackground = named("ProStacked.Status.mergedBackground", 0xEEE8F8, 0x373044)
    val mergedForeground = named("ProStacked.Status.mergedForeground", 0x7655A0, 0xB7A0D4)
    val attentionForeground = named("ProStacked.Status.attentionForeground", 0xA55A16, 0xE5A04F)

    val stackReadyNode = named("ProStacked.Stack.readyNode", 0x267A43, 0x59B865)
    val stackBlockedNode = named("ProStacked.Stack.blockedNode", 0x807516, 0xCDC250)
    val stackIdleNode = named("ProStacked.Stack.idleNode", 0x73767C, 0x9AA0A8)
    val stackLine = named("ProStacked.Stack.lineColor", 0x94999F, 0x60666D)
    val stackPreviewLine = named("ProStacked.Stack.previewLineColor", 0x90949C, 0x737780)

    val mergeReady = named("ProStacked.MergeIndicator.ready", 0x368346, 0x57965C)
    val mergeBlocked = named("ProStacked.MergeIndicator.blocked", 0xDB3B4B, 0xDB5C5C)
    val mergeWaiting = named("ProStacked.MergeIndicator.waiting", 0xA16909, 0xCCA458)

    val checkPassed = named("Label.successForeground", 0x257339, 0x81C995)
    val checkFailed = named("Label.errorForeground", 0xB3261E, 0xF28B82)
    val checkPending = named("Label.warningForeground", 0x876000, 0xE8BD69)

    val cardBackground = named("ProStacked.Card.background", 0xF7F8FA, 0x222427)
    val cardBorder = named("ProStacked.Card.borderColor", 0xDFE1E5, 0x393B40)
    val previewCardBackground = named("ProStacked.Card.previewBackground", 0xF5F6F8, 0x25272B)
    val bannerInfoBackground = named("Banner.infoBackground", 0xE9F0FD, 0x253756)
    val bannerWarningBackground = named("Banner.warningBackground", 0xFFF4D6, 0x453922)

    val codeBackground = named("ProStacked.Code.blockBackground", 0xEFF0F2, 0x343639)
    val inlineCodeBackground = named("ProStacked.Code.inlineBackground", 0xE6E8EB, 0x343639)
    val diffRemovedLine = named("ProStacked.Diff.removedLineBackground", 0xFFEBE9, 0x482B30)
    val diffAddedLine = named("ProStacked.Diff.addedLineBackground", 0xDAFBE1, 0x253F2D)
    val diffRemovedText = named("ProStacked.Diff.removedTextBackground", 0xFFB8B0, 0x903E48)
    val diffAddedText = named("ProStacked.Diff.addedTextBackground", 0x8BE9A6, 0x216C40)
    val modifiedFile = named("ProStacked.Diff.modifiedForeground", 0x2866A6, 0x6C9CFA)

    val ai = named("ProStacked.AI.foreground", 0x7952B8, 0xB695F2)
    val aiAccent = named("ProStacked.Comment.aiAccent", 0x827197, 0x89799E)
    val aiAssessmentBackground = named("ProStacked.Comment.aiAssessmentBackground", 0xEEE7FA, 0x30223F)
    val publishedAccent = named("ProStacked.Comment.publishedAccent", 0xA5A7AB, 0x5A5D63)
    val humanDraftAccent = named("ProStacked.Comment.humanDraftAccent", 0x9B8058, 0xAB9166)
    val commentStatusForeground = named("ProStacked.Comment.statusForeground", 0x60656D, 0xBDC0C7)
    val replySeparator = named("ProStacked.Comment.replySeparatorColor", 0xB8BDC5, 0x50545B)

    val severityHighForeground = named("Label.errorForeground", 0xA6474E, 0xEEA0A6)
    val severityMediumBackground = named("Banner.warningBackground", 0xFFF2CE, 0x514225)
    val severityMediumForeground = named("Label.warningForeground", 0x806016, 0xE8C46D)
    val severityLowBackground = named("Banner.infoBackground", 0xE8F0FC, 0x293A50)
    val severityLowForeground = named("ProStacked.Severity.lowForeground", 0x2866A6, 0x8EB7F5)

    val recommendationAttentionBackground = named("ProStacked.AI.attentionBackground", 0xF2EADB, 0x393328)
    val recommendationAttentionForeground = named("ProStacked.AI.attentionForeground", 0x806021, 0xD1B780)
    val recommendationClearBackground = named("ProStacked.AI.clearBackground", 0xE4EEE7, 0x28392F)
    val recommendationClearForeground = named("ProStacked.AI.clearForeground", 0x326344, 0x89BC98)
}
