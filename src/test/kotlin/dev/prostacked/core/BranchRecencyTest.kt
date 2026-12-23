package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class BranchRecencyTest {
    @TempDir lateinit var temp: Path

    @Test fun `newest activity comes first and a branch on both sides is listed once with its newer time`() {
        val output = """
            refs/heads/main	100
            refs/heads/old	50
            refs/heads/shared	10
            refs/remotes/origin/HEAD	100
            refs/remotes/origin/shared	300
            refs/remotes/origin/teammate	200
            refs/remotes/upstream/other	999
        """.trimIndent()
        val refs = parseBranchRefs(output, "origin", mapOf("old" to 400)).byRecency()
        assertEquals(listOf("old", "shared", "teammate", "main"), refs.map { it.name })
        assertEquals(BranchRef("shared", "refs/heads/shared", true, 300), refs[1])
        assertFalse(refs.single { it.name == "teammate" }.local)
    }

    @Test fun `ties are alphabetical and pinned names move to the top in order`() {
        val refs = listOf(BranchRef("b", "refs/heads/b", true, 5), BranchRef("a", "refs/heads/a", true, 5), BranchRef("c", "refs/heads/c", true, 9)).byRecency()
        assertEquals(listOf("c", "a", "b"), refs.map { it.name })
        assertEquals(listOf("b", "c", "a"), refs.pinned("b", "missing", null) { it.name }.map { it.name })
    }

    @Test fun `reflogs count creation resets and switches as activity`() {
        val common = temp.resolve("common"); val gitDir = temp.resolve("worktree")
        Files.createDirectories(common.resolve("logs/refs/heads/feature"))
        Files.writeString(common.resolve("logs/refs/heads/feature/new"),
            "0000 1111 Test <t@example.invalid> 1000 +0000\tbranch: Created from main\n1111 2222 Test <t@example.invalid> 1500 +0100\treset: moving to HEAD~1\n")
        Files.createDirectories(gitDir.resolve("logs"))
        Files.writeString(gitDir.resolve("logs/HEAD"),
            "1111 2222 Test <t@example.invalid> 1200 +0000\tcheckout: moving from main to feature/new\n" +
                "2222 3333 Test <t@example.invalid> 2000 +0000\tcheckout: moving from feature/new to main\n" +
                "3333 4444 Test <t@example.invalid> 2500 +0000\tcommit: unrelated\n")
        assertEquals(mapOf("feature/new" to 1500L, "main" to 2000L), reflogActivity(common, gitDir))
    }

    @Test fun `a branch created from an old commit sorts above older work`() {
        val git = GitWorkspace(temp, ProcessRunner())
        git.git("init", "-b", "main"); git.git("config", "user.email", "t@example.invalid"); git.git("config", "user.name", "Test")
        git.git("config", "core.logAllRefUpdates", "true")
        Files.writeString(temp.resolve("f"), "x"); git.git("add", ".")
        git.git("-c", "commit.gpgsign=false", "commit", "-m", "old", "--date=2001-01-01T00:00:00Z")
        git.git("branch", "fresh")
        val reflog = git.commonDir().resolve("logs/refs/heads/fresh")
        assertTrue(Files.exists(reflog))
        val fresh = git.branchRefs().single { it.name == "fresh" }
        assertTrue(fresh.updated >= System.currentTimeMillis() / 1000 - 60)
    }

    @Test fun `remote-only branches become local branches tracking the remote`() {
        val remote = temp.resolve("remote.git"); val clone = Files.createDirectory(temp.resolve("clone"))
        val git = GitWorkspace(clone, ProcessRunner())
        git.git("init", "-b", "main"); git.git("config", "user.email", "t@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(clone.resolve("f"), "x"); git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "base")
        git.git("init", "--bare", remote.toString()); git.git("remote", "add", "origin", remote.toString())
        git.git("branch", "theirs"); git.git("push", "origin", "main", "theirs"); git.git("branch", "-D", "theirs")
        git.git("fetch", "origin")
        assertEquals(setOf("theirs"), git.branchRefs("origin").byRecency().filterNot { it.local }.map { it.name }.toSet())
        assertEquals(listOf("theirs"), git.trackRemoteBranches(listOf("main", "theirs", "brand-new"), "origin"))
        assertEquals("origin/theirs", git.git("rev-parse", "--abbrev-ref", "theirs@{upstream}"))
        assertEquals(emptyList(), git.trackRemoteBranches(listOf("theirs"), "origin"))
    }
}
