package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class StackLayerCountsTest {
    @TempDir lateinit var root: Path
    @Test fun `counts exclude inherited commits and handle file names with whitespace`() {
        val git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "main"); git.git("config", "user.name", "Test"); git.git("config", "user.email", "test@example.invalid")
        fun commit(name: String) {
            Files.writeString(root.resolve(name), name); git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", name)
        }
        commit("base"); git.git("switch", "-c", "one"); commit("one")
        git.git("switch", "-c", "two"); commit("two with spaces"); commit("three\nwith newline")
        assertEquals(StackLayerCounts(2, 2), git.layerCounts("one", "two"))
        assertEquals(StackLayerCounts(3, 3), git.layerCounts("main", "two"))
        assertEquals(StackLayerCounts(0, 0), git.layerCounts("two", "two"))
    }
    @Test fun `remote layer counts use PR totals rather than the last commit node count`() {
        val delegate = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit): CommandResult {
                if (arguments.first() == "gh") return CommandResult(0, """{"data":{"repository":{"pr7":{"state":"OPEN","title":"Layer","isDraft":false,"additions":8,"deletions":1,"changedFiles":4,"commits":{"totalCount":9,"nodes":[{"commit":{"statusCheckRollup":{"state":"SUCCESS"}}}]}}}}}""", "")
                if (arguments.contains("for-each-ref")) return CommandResult(0, "", "")
                if (arguments.contains("symbolic-ref")) return CommandResult(0, "main", "")
                return CommandResult(1, "", "no local refs")
            }
        }
        val result = StackDetailsLoader(Repository(root, "owner", "repo"), delegate, Cancellation())
            .load(PrStack(1, "main", listOf(StackLayer("feature", 7))))
        assertEquals(StackLayerCounts(4, 9), result.layers.single().counts)
    }
}
