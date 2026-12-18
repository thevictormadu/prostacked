package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class PrWorktreesTest {
    @TempDir lateinit var directory: Path
    private fun fixture(): Triple<GitWorkspace, Repository, PullRequest> {
        val root = Files.createDirectory(directory.resolve("main checkout"))
        val git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "main")
        git.git("config", "user.email", "test@example.invalid"); git.git("config", "user.name", "Test")
        Files.writeString(root.resolve("base.txt"), "base\n")
        git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "base")
        val base = git.head()
        git.git("switch", "-c", "feature")
        Files.writeString(root.resolve("only-in-pr.txt"), "published\n")
        git.git("add", "."); git.git("-c", "commit.gpgsign=false", "commit", "-m", "feature")
        val head = git.head()
        git.git("switch", "main")
        return Triple(git, Repository(root, "acme", "app"), PullRequest(1, "Test", "", "me", "feature", "main", head, base, "open", false, "", "id", "acme/app"))
    }
    @Test fun `published files load from another worktree without checkout or local edits`() {
        val (git, repo, pr) = fixture()
        val other = directory.resolve("feature checkout")
        git.git("worktree", "add", other.toString(), "feature")
        Files.writeString(other.resolve("only-in-pr.txt"), "unpublished edits\n")
        assertFalse(Files.exists(repo.root.resolve("only-in-pr.txt")))
        assertEquals("published\n", GitHubGateway(repo.root, git.runner).content(repo, "only-in-pr.txt", pr.headSha))
        assertEquals("main", git.branch())
        assertEquals("unpublished edits\n", Files.readString(other.resolve("only-in-pr.txt")))
        val trees = git.worktrees()
        assertTrue(sameWorktreePath(other, assertNotNull(prWorktree(trees, pr, repo.slug)).path))
        assertEquals("In another worktree", worktreeLabel(trees, pr, repo.slug, repo.root))
        assertNull(worktreeLabel(trees, pr, repo.slug, other))
        assertNull(prWorktree(trees, pr.copy(headRepository = "fork/app", headSha = "different"), repo.slug))
    }
    @Test fun `explicit worktree creation preserves current checkout and dirty work`() {
        val (git, repo, pr) = fixture()
        val remote = directory.resolve("remote.git")
        git.git("clone", "--bare", repo.root.toString(), remote.toString())
        // --git-dir avoids implicit bare-repository discovery, which safe.bareRepository=explicit forbids.
        git.git("--git-dir=$remote", "update-ref", "refs/pull/1/head", pr.headSha)
        git.git("remote", "add", "origin", remote.toString())
        Files.writeString(repo.root.resolve("base.txt"), "my edits\n")
        val target = directory.resolve("new worktree")
        assertEquals(target, git.createPrWorktree(pr, repo, target, Cancellation()))
        assertEquals("main", git.branch())
        assertEquals("my edits\n", Files.readString(repo.root.resolve("base.txt")))
        assertEquals(pr.headSha, GitWorkspace(target, git.runner).head())
        assertFailsWith<IllegalStateException> { git.createPrWorktree(pr, repo, directory.resolve("duplicate"), Cancellation()) }
    }
    @Test fun `nul porcelain preserves paths with whitespace and excludes prunable matches`() {
        val parsed = parseWorktrees("worktree /tmp/with\nnewline\u0000HEAD abc\u0000branch refs/heads/topic\u0000prunable missing\u0000\u0000")
        assertEquals(Path.of("/tmp/with\nnewline"), parsed.single().path)
        assertTrue(parsed.single().unavailable)
    }
}
