package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.project.DumbAwareAction
import java.awt.Point
import javax.swing.Icon
import javax.swing.JComponent

/** Wording shared by every ProStacked menu. Actions in the IDE's own menus use title case and live in the bundle. */
internal object MenuText {
    const val REVIEW = "Review PR"
    const val CHECKOUT = "Check out branch…"
    const val GITHUB = "View on GitHub"
    const val COPY_PR = "Copy PR URL"
    const val COPY_BRANCH = "Copy branch name"
    const val OPEN_STACK = "Open stack"
    const val COPY_STACK = "Copy stack URL"
    const val COPY_ALL_PRS = "Copy all PR URLs"
}

/** One icon per meaning. AllIcons.Actions.CheckOut is the IDE's Update Project icon, so only Sync uses it. */
internal object MenuIcons {
    val Review: Icon = AllIcons.Actions.Preview
    val Checkout: Icon = AllIcons.Vcs.Branch
    val GitHub: Icon = AllIcons.Vcs.Vendors.Github
    val Copy: Icon = AllIcons.Actions.Copy
    val Stack: Icon get() = ProStackedIcons.Stack
}

/** Collected apart from the platform's group, which can't be filled without a running IDE. */
internal class MenuItems {
    val actions = mutableListOf<AnAction>()
    fun separator() { actions.add(Separator.create()) }
    fun item(text: String, icon: Icon? = null, enabled: () -> Boolean = { true }, run: () -> Unit) {
        actions.add(object : DumbAwareAction(text, null, icon) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) { e.presentation.isEnabled = enabled() }
            override fun actionPerformed(e: AnActionEvent) { if (enabled()) run() }
        })
    }
}

/** The same choices for a PR in the inbox and a layer in a stack. A layer without a PR gets only the branch actions. */
internal class PullRequestMenu(
    val branch: String,
    val url: String?,
    val canReview: () -> Boolean,
    val review: (() -> Unit)?,
    val canCheckout: () -> Boolean,
    val checkout: () -> Unit,
) {
    fun addTo(items: MenuItems, more: MenuItems.() -> Unit = {}) = with(items) {
        review?.let { item(MenuText.REVIEW, MenuIcons.Review, canReview, it) }
        item(MenuText.CHECKOUT, MenuIcons.Checkout, canCheckout, checkout)
        more()
        separator()
        if (review != null) {
            val link = url?.takeIf { it.isNotBlank() }
            item(MenuText.GITHUB, MenuIcons.GitHub, { link != null }) { link?.let { BrowserUtil.browse(it) } }
            item(MenuText.COPY_PR, MenuIcons.Copy, { link != null }) { link?.let(::copyToClipboard) }
        }
        item(MenuText.COPY_BRANCH, MenuIcons.Copy) { copyToClipboard(branch) }
    }
}

/** The link and copy choices for a stack in either inbox view. More stack actions lists the same ones. */
internal fun MenuItems.stackLinkItems(url: String?, pullRequestUrls: List<String>) {
    item(MenuText.GITHUB, MenuIcons.GitHub, { url != null }) { url?.let { BrowserUtil.browse(it) } }
    item(MenuText.COPY_STACK, MenuIcons.Copy, { url != null }) { url?.let(::copyToClipboard) }
    item(MenuText.COPY_ALL_PRS, MenuIcons.Copy, { pullRequestUrls.isNotEmpty() }) { copyToClipboard(pullRequestUrls.joinToString("\n")) }
}

internal fun showContextMenu(place: String, owner: JComponent, point: Point, items: MenuItems.() -> Unit) =
    ActionManager.getInstance().createActionPopupMenu(place, DefaultActionGroup(MenuItems().apply(items).actions)).component.show(owner, point.x, point.y)
