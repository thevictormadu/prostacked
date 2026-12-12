package dev.prostacked.ui

import dev.prostacked.core.ChangedFile
import org.junit.jupiter.api.Test
import kotlin.test.*

class DiffFileNavigationTest {
    private fun file(path: String, status: String = "modified") = ChangedFile(path, null, status, 1, 1, "")
    private val files = listOf(file("tests/Auth.cs", "removed"), file("src/Auth.cs", "renamed"), file("docs/auth.md", "added"))

    @Test fun `file navigation matches tree order and stops at each end`() {
        val middle = DiffFileNavigation(files, "src/Auth.cs")
        assertEquals("2/3 files", middle.label)
        assertEquals("docs/auth.md", middle.adjacent(-1)?.path)
        assertEquals("tests/Auth.cs", middle.adjacent(1)?.path)
        assertEquals("removed", middle.adjacent(1)?.status)
        assertNull(DiffFileNavigation(files, "docs/auth.md").adjacent(-1))
        assertNull(DiffFileNavigation(files, "tests/Auth.cs").adjacent(1))
    }

    @Test fun `empty and inactive selections cannot navigate`() {
        assertEquals("0/0 files", DiffFileNavigation(emptyList(), null).label)
        assertNull(DiffFileNavigation(emptyList(), null).adjacent(1))
        assertNull(DiffFileNavigation(files, "old/file.cs").adjacent(1))
        assertNull(DiffFileNavigation(files, null).adjacent(-1))
    }

    @Test fun `refresh keeps selected path or chooses nearest surviving file`() {
        val nav = DiffFileNavigation(files, "src/Auth.cs")
        val expanded = files + file("a-new-file.md")
        assertEquals("src/Auth.cs", nav.selectionAfterRefresh(expanded, "src/Auth.cs"))
        assertEquals("tests/Auth.cs", nav.selectionAfterRefresh(files.filterNot { it.path == "src/Auth.cs" }, "src/Auth.cs"))
        assertEquals("docs/auth.md", nav.selectionAfterRefresh(listOf(files.last()), "src/Auth.cs"))
        assertNull(nav.selectionAfterRefresh(emptyList(), "src/Auth.cs"))
        assertNull(nav.selectionAfterRefresh(expanded, null))
    }
}
