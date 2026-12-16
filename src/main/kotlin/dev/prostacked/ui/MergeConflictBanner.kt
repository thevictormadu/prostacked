package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import java.awt.BorderLayout

internal class MergeConflictBanner(onResolve: () -> Unit) {
    private val message = JBLabel("", AllIcons.General.BalloonError, JBLabel.LEADING).apply {
        putClientProperty("html.disable", true)
    }
    private var url: String? = null
    private val resolve = ActionLink("Resolve conflicts…").apply {
        autoHideOnDisable = false
        addActionListener { onResolve() }
    }
    private val github = ActionLink("View on GitHub").apply {
        icon = AllIcons.Vcs.Vendors.Github
        addActionListener { url?.let { BrowserUtil.browse(it) } }
    }
    val panel = ActionBanner(warning = true).apply {
        add(message)
        add(row(resolve, github).apply { isOpaque = false }, BorderLayout.SOUTH)
    }

    fun update(text: String, target: String?, available: Boolean) {
        message.text = text
        message.toolTipText = text
        url = target?.takeIf { it.startsWith("https://") }
        github.isVisible = url != null
        resolve.isEnabled = available
    }
}
