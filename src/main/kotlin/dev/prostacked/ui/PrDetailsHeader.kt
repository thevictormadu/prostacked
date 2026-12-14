package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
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
import javax.swing.*

internal class PrDetailsHeader(openBrowser: () -> Unit, openBaseMenu: () -> Unit, openSummary: () -> Unit) : JPanel(BorderLayout()) {
    private var pullRequestUrl = ""
    private val openOnGithub = JMenuItem("Open on GitHub", AllIcons.Vcs.Vendors.Github).apply {
        addActionListener { openBrowser() }
    }
    private val copyPrUrl = JMenuItem("Copy PR URL", AllIcons.Actions.Copy).apply {
        addActionListener {
            if (pullRequestUrl.isNotBlank()) CopyPasteManager.getInstance().setContents(StringSelection(pullRequestUrl))
        }
    }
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
        componentPopupMenu = JPopupMenu().apply {
            add(openOnGithub)
            add(copyPrUrl)
        }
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
    val count = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }

    init {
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
        val summary = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            border = JBUI.Borders.empty(12, 0, 14, 0)
            add(ActionLink("View activities and checks").apply { addActionListener { openSummary() } })
        }
        add(JPanel(BorderLayout()).apply { add(identity, BorderLayout.NORTH); add(summary) }, BorderLayout.NORTH)
        add(JSeparator(), BorderLayout.SOUTH)
    }

    fun update(pr: PullRequest, fileCount: Int) {
        pullRequestUrl = pr.url
        openOnGithub.isEnabled = pr.url.isNotBlank()
        copyPrUrl.isEnabled = pr.url.isNotBlank()
        title.text = pr.title; title.toolTipText = pr.title
        number.text = "#${pr.number}"; number.isEnabled = pr.url.isNotBlank()
        number.accessibleContext.accessibleName = "Pull request #${pr.number}, view in browser"
        badge.setPullRequest(pr)
        head.text = pr.head; head.toolTipText = "Current PR branch: ${pr.head}"
        base.text = pr.base; base.toolTipText = "Base branch: ${pr.base} · Pull request and copy actions"
        base.accessibleContext.accessibleName = "Base branch ${pr.base}, open actions"
        count.text = "$fileCount ${if (fileCount == 1) "file" else "files"}"
        count.toolTipText = "$fileCount changed ${if (fileCount == 1) "file" else "files"}"
    }
}
