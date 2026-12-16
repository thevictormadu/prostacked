package dev.prostacked.ui

import dev.prostacked.core.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.test.*

class CommitInspectionTest {
    private fun file(path: String) = ChangedFile(path, null, "modified", 1, 1, "")
    private val review = DemoData.state(Path.of("/tmp/demo")).let { state ->
        val snapshot = DemoData.snapshot(state.pulls.first()).copy(files = listOf(file("a").copy(viewed = true), file("b")))
        state.copy(snapshot = snapshot, selectedDiffPath = "a")
    }
    private fun preview(vararg paths: String) = CreationDiffPreview("parent", "selected", paths.map(::file))

    @Test fun `history keeps the same file and isolates navigation from review progress`() {
        val first = review.switchComparison(preview("z", "a"))
        assertEquals("a", first.displayedPath)
        val second = first.switchComparison(preview("z", "c"))
        assertEquals("c", second.displayedPath)
        assertEquals("a", second.selectedDiffPath)
        assertSame(review.snapshot, second.snapshot)
        assertEquals("a", second.switchComparison(null).displayedPath)
        assertEquals("b", second.switchComparison(preview("b")).switchComparison(null).selectedDiffPath)
    }

    @Test fun `empty commit cannot display the full PR selection`() {
        val empty = review.switchComparison(preview())
        assertNull(empty.displayedPath)
        assertEquals("a", empty.switchComparison(null).displayedPath)
    }

    @Test fun `renamed files follow their destination when switching revisions`() {
        val renamed = file("z").copy(previousPath = "a", status = "renamed")
        assertEquals("z", comparisonPath(listOf(file("b"), renamed), "a", "b"))
    }

    @Test fun `arrows follow the same authored date ordering as the picker`() {
        val old = CreationCommit("older", "", "", "2026-12-13T18:00:00Z")
        val new = old.copy(sha = "newer", authoredAt = "2026-12-13T17:30:00-01:00")
        assertEquals(listOf(new, old), commitsNewestFirst(listOf(old, new)))
    }

    @Test fun `only revision changes reset inspection during refresh`() {
        val current = review.switchComparison(preview("b"))
        val snapshot = requireNotNull(current.snapshot)
        val refresh = current.copy(revision = current.revision + 1)
        assertSame(refresh, refresh.validateInspection(current))
        for (pr in listOf(snapshot.pr.copy(headSha = "new"), snapshot.pr.copy(base = "release"))) {
            val changed = refresh.copy(snapshot = snapshot.copy(pr = pr)).validateInspection(current)
            assertNull(changed.inspection)
            assertEquals("b", changed.displayedPath)
        }
    }
}
