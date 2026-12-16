package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.ui.PopupHandler
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.PullRequest
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.datatransfer.StringSelection
import javax.swing.Icon
import javax.swing.*

internal class PrDetailsHeader(openBrowser: () -> Unit, openBaseMenu: () -> Unit) : JPanel(BorderLayout()) {
    private var pullRequestUrl = ""
    private val title = JBLabel().apply {
        putClientProperty("html.disable", true)
        font = font.deriveFont(Font.BOLD, font.size2D + 2)
        minimumSize = Dimension(0, preferredSize.height)
    }
    private val number = ActionLink("").apply {
        icon = AllIcons.Vcs.Vendors.Github
        foreground = UIUtil.getLabelForeground()
        font = font.deriveFont(Font.BOLD, font.size2D + 3)
        toolTipText = "View on GitHub · Right-click for actions"
        addActionListener { openBrowser() }
    }
    private val badge = PullRequestStateBadge()
    private val head = object : JBLabel() { override fun getMaximumSize(): Dimension = preferredSize }.apply {
        putClientProperty("html.disable", true)
        icon = AllIcons.Vcs.Branch
        foreground = UIUtil.getContextHelpForeground()
        font = font.deriveFont(font.size2D - 1)
        minimumSize = Dimension(0, preferredSize.height)
    }
    val base = object : ActionLink("") { override fun getMaximumSize(): Dimension = preferredSize }.apply {
        putClientProperty("html.disable", true)
        foreground = head.foreground
        font = head.font
        minimumSize = Dimension(0, preferredSize.height)
        addActionListener { openBaseMenu() }
    }

    init {
        val githubActions = DefaultActionGroup(
            githubAction("Open on GitHub", AllIcons.Vcs.Vendors.Github) { openBrowser() },
            githubAction("Copy PR URL", AllIcons.Actions.Copy) { url ->
                CopyPasteManager.getInstance().setContents(StringSelection(url))
            }
        )
        PopupHandler.installPopupMenu(number, githubActions, "ProStacked.PrHeader")

        border = JBUI.Borders.empty(12, 12, 6, 12)
        val identity = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
                add(title)
                add(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply {
                    add(number); add(badge)
                }, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(JPanel().apply {
                layout = BoxLayout(this, BoxLayout.X_AXIS)
                add(head)
                add(JBLabel("→").apply {
                    foreground = UIUtil.getContextHelpForeground()
                    border = JBUI.Borders.empty(0, 6)
                })
                add(base)
                add(Box.createHorizontalGlue())
            })
        }
        identity.border = JBUI.Borders.emptyBottom(10)
        add(identity, BorderLayout.NORTH)
        add(JSeparator(), BorderLayout.SOUTH)
    }

    private fun githubAction(text: String, icon: Icon, perform: (String) -> Unit): DumbAwareAction =
        object : DumbAwareAction(text, null, icon) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT

            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = pullRequestUrl.isNotBlank()
            }

            override fun actionPerformed(e: AnActionEvent) {
                pullRequestUrl.takeIf { it.isNotBlank() }?.let(perform)
            }
        }

    fun update(pr: PullRequest) {
        pullRequestUrl = pr.url
        title.text = pr.title; title.toolTipText = pr.title
        number.text = "#${pr.number}"; number.isEnabled = pr.url.isNotBlank()
        number.accessibleContext.accessibleName = "Pull request #${pr.number}, view in browser"
        badge.setPullRequest(pr)
        head.text = pr.head; head.toolTipText = "Current PR branch: ${pr.head}"
        base.text = pr.base; base.toolTipText = "Base branch: ${pr.base} · Pull request and copy actions"
        base.accessibleContext.accessibleName = "Base branch ${pr.base}, open actions"
    }
}
