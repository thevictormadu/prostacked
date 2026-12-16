package dev.prostacked.ui

import com.intellij.openapi.util.IconLoader

internal object ProStackedIcons {
    val RebaseMenu = menuIcon(com.intellij.icons.AllIcons.Vcs.Merge)
    val MoreMenu = menuIcon(com.intellij.icons.AllIcons.Actions.MoreHorizontal)

    private fun menuIcon(base: javax.swing.Icon): javax.swing.Icon = object : javax.swing.Icon {
        override fun getIconWidth() = base.iconWidth + com.intellij.util.ui.JBUI.scale(5)
        override fun getIconHeight() = base.iconHeight
        override fun paintIcon(c: java.awt.Component?, g: java.awt.Graphics, x: Int, y: Int) {
            base.paintIcon(c, g, x, y)
            val copy = g.create() as java.awt.Graphics2D
            copy.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            copy.color = com.intellij.util.ui.UIUtil.getLabelForeground()
            val right = x + iconWidth - 1
            val bottom = y + iconHeight - 1
            val size = com.intellij.util.ui.JBUI.scale(4)
            copy.fillPolygon(intArrayOf(right - size, right, right), intArrayOf(bottom, bottom - size, bottom), 3)
            copy.dispose()
        }
    }

    val Stack = IconLoader.getIcon("/icons/prostacked.svg", ProStackedIcons::class.java)
    val Unstack = IconLoader.getIcon("/icons/unstack.svg", ProStackedIcons::class.java)
    val AnalyzeAi = IconLoader.getIcon("/icons/analyzeAi.svg", ProStackedIcons::class.java)
    val FixAi = IconLoader.getIcon("/icons/fixAi.svg", ProStackedIcons::class.java)
    val FeedbackAi = IconLoader.getIcon("/icons/feedbackAi.svg", ProStackedIcons::class.java)
    val GenerateAi = IconLoader.getIcon("/icons/generateAi.svg", ProStackedIcons::class.java)
    val ReviewAi = IconLoader.getIcon("/icons/reviewAi.svg", ProStackedIcons::class.java)
    val AddComment = IconLoader.getIcon("/icons/addComment.svg", ProStackedIcons::class.java)
    val ReviewComments = IconLoader.getIcon("/icons/reviewComments.svg", ProStackedIcons::class.java)
    val PublishComments = IconLoader.getIcon("/icons/publishComments.svg", ProStackedIcons::class.java)
}
