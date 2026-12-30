package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import java.awt.BorderLayout

internal class MergeConflictBanner(onPush: () -> Unit = {}, onResolve: () -> Unit) {
    private val message = JBLabel("", AllIcons.General.BalloonError, JBLabel.LEADING).apply {
        putClientProperty("html.disable", true)
    }
    private var url: String? = null
    private val resolve = ActionLink("Resolve conflicts…").apply {
        autoHideOnDisable = false
        addActionListener { onResolve() }
    }
    private val push = ActionLink("Push stack…").apply {
        autoHideOnDisable = false
        isVisible = false
        addActionListener { onPush() }
    }
    private val github = ActionLink("View on GitHub").apply {
        icon = AllIcons.Vcs.Vendors.Github
        addActionListener { url?.let { BrowserUtil.browse(it) } }
    }
    val panel = ActionBanner(warning = true).apply {
        add(message)
        add(row(resolve, push, github).apply { isOpaque = false }, BorderLayout.SOUTH)
    }

    fun update(text: String, target: String?, available: Boolean, needsPush: Boolean = false) {
        message.text = text
        message.toolTipText = text
        url = target?.takeIf { it.startsWith("https://") }
        github.isVisible = url != null
        message.icon = if (needsPush) AllIcons.General.BalloonInformation else AllIcons.General.BalloonError
        resolve.isVisible = !needsPush; push.isVisible = needsPush
        resolve.isEnabled = available; push.isEnabled = available
    }
}
