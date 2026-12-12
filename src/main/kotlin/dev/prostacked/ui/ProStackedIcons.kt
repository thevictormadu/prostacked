package dev.prostacked.ui

import com.intellij.openapi.util.IconLoader

internal object ProStackedIcons {
    val Unstack = IconLoader.getIcon("/icons/unstack.svg", ProStackedIcons::class.java)
    val AnalyzeAi = IconLoader.getIcon("/icons/analyzeAi.svg", ProStackedIcons::class.java)
    val FixAi = IconLoader.getIcon("/icons/fixAi.svg", ProStackedIcons::class.java)
    val ReviewAi = IconLoader.getIcon("/icons/reviewAi.svg", ProStackedIcons::class.java)
    val AddComment = IconLoader.getIcon("/icons/addComment.svg", ProStackedIcons::class.java)
    val ReviewComments = IconLoader.getIcon("/icons/reviewComments.svg", ProStackedIcons::class.java)
    val PublishComments = IconLoader.getIcon("/icons/publishComments.svg", ProStackedIcons::class.java)
}
