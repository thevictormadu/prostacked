package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import javax.swing.tree.DefaultMutableTreeNode
import kotlin.test.*

class ReviewNavigationTest {
    private val repo = Repository(Path.of("/work/app"), "acme", "app")
    private val pr = PullRequest(7, "Authentication", "", "alex", "feature/auth", "main", "head", "base", "open", false, "", "", repo.slug)
    private val snapshot = ReviewSnapshot(pr, emptyList(), emptyList(), emptyList(), emptyList(), "head")
    private val key = ReviewTabKey(repo.root.toString(), repo.slug, 7, ReviewTabKind.DIFF, "")
    private val state = WorkspaceState(repository = repo, snapshot = snapshot, branch = pr.head, reviewDetails = true)

    @Test fun `published tabs survive checkout but cannot bind to another account repository or PR`() {
        assertEquals(snapshot, state.snapshotFor(key))
        assertEquals(snapshot, state.copy(branch = "main").snapshotFor(key))
        assertNull(state.copy(account = "different").snapshotFor(key))
        assertNull(state.copy(snapshot = snapshot.copy(pr = pr.copy(number = 8))).snapshotFor(key))
        assertNull(state.copy(repository = repo.copy(name = "another-app")).snapshotFor(key))
        assertNull(state.copy(repository = repo.copy(root = Path.of("/another/worktree"))).snapshotFor(key))
        assertNull(state.copy(snapshot = null).snapshotFor(key))
    }
    @Test fun `returning to list preserves active review and separate editor tab identities`() {
        val listState = state.copy(reviewDetails = false)
        assertEquals(snapshot, listState.snapshotFor(key))
        val summary = ReviewVirtualFile(key.copy(kind = ReviewTabKind.SUMMARY), pr)
        val diff = ReviewVirtualFile(key, pr)
        assertEquals("Authentication #7", summary.name)
        assertEquals("Diff for Pull Request #7", diff.name)
        assertNotEquals(summary.key, diff.key)
    }
    @Test fun `file tree keeps same-named files separate and retains removed and renamed file data`() {
        val files = listOf(
            ChangedFile("src/auth/User.cs", "src/User.cs", "renamed", 1, 1, "patch"),
            ChangedFile("tests/auth/User.cs", null, "removed", 0, 8, "patch"),
            ChangedFile("README.md", null, "modified", 3, 0, "patch"),
        )
        val root = changedFilesRoot(files)
        val entries = root.depthFirstEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>().map { it.userObject as FileTreeEntry }
        assertEquals(files.toSet(), entries.mapNotNull { it.file }.toSet())
        assertEquals(2, entries.count { it.name == "User.cs" })
        assertTrue(entries.any { it.path == "src/auth" && it.file == null })
        assertEquals("src/User.cs", entries.single { it.path == "src/auth/User.cs" }.file?.previousPath)
    }
}
