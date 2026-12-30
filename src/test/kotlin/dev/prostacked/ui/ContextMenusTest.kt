package dev.prostacked.ui

import com.intellij.openapi.actionSystem.Separator
import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class ContextMenusTest {
    private fun MenuItems.labels() = actions.filter { it !is Separator }.map { it.templatePresentation.text }
    private fun menu(pr: Boolean) = PullRequestMenu("feature", "https://github.com/acme/app/pull/3".takeIf { pr }, { true }, if (pr) ({}) else null, { true }, {})

    @Test fun `inbox pull requests and stack layers share the same choices`() {
        val inbox = MenuItems().apply { menu(true).addTo(this) { item(MenuText.OPEN_STACK, MenuIcons.Stack) {} } }
        val layer = MenuItems().apply { menu(true).addTo(this) }
        assertEquals(listOf("Review PR", "Check out branch…", "View on GitHub", "Copy PR URL", "Copy branch name"), layer.labels())
        assertEquals(layer.labels(), inbox.labels() - MenuText.OPEN_STACK)
        assertTrue(inbox.actions.filter { it !is Separator }.all { it.templatePresentation.icon != null }, "Shared items always carry an icon")
    }
    @Test fun `a layer without a pull request offers only branch actions`() {
        assertEquals(listOf("Check out branch…", "Copy branch name"), MenuItems().apply { menu(false).addTo(this) }.labels())
    }
    @Test fun `review checkout and stack have different icons`() {
        assertEquals(3, setOf(MenuIcons.Review, MenuIcons.Checkout, MenuIcons.Stack).size)
        assertFalse(com.intellij.icons.AllIcons.Actions.CheckOut in setOf(MenuIcons.Review, MenuIcons.Checkout), "Reserved for Sync")
    }
    @Test fun `a layer links to its pull request even when the inbox has not loaded it`() {
        val state = WorkspaceState(Repository(Path.of("/tmp/app"), "acme", "app"), "me", emptyList())
        assertEquals("https://github.com/acme/app/pull/7", state.pullRequestUrl(7))
        assertNull(WorkspaceState().pullRequestUrl(7))
    }
}
