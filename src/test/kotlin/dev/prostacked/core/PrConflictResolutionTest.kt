package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class PrConflictResolutionTest {
    @TempDir lateinit var root: Path

    private fun fixture(): Pair<GitWorkspace, PullRequest> {
        val git = GitWorkspace(root, ProcessRunner())
        git.git("init", "-b", "main")
        git.git("config", "user.name", "Test")
        git.git("config", "user.email", "test@example.com")
        git.git("config", "commit.gpgsign", "false")
        git.git("config", "rerere.enabled", "false")
        fun commit(text: String) {
            Files.writeString(root.resolve("file.txt"), text)
            git.git("add", "file.txt")
            git.git("commit", "-m", text)
        }
        commit("initial")
        git.git("branch", "feature")
        commit("main change")
        val base = git.head()
        git.git("switch", "feature")
        commit("feature change")
        git.git("init", "--bare", "acme/app.git")
        git.git("remote", "add", "origin", root.resolve("acme/app.git").toString())
        git.git("push", "origin", "feature", "main")
        Files.writeString(root.resolve(".git/info/exclude"), "acme/\n")
        return git to PullRequest(8, "test", "", "alex", "feature", "main", git.head(), base,
            "open", false, "", "", "acme/app", mergeable = "dirty")
    }

    private fun resolve(mode: ConflictMode, race: Boolean = false) {
        val (git, pr) = fixture()
        val repo = Repository(root, "acme", "app")
        val plan = ResolutionPlan(pr, git.fetchConflictBase(repo, pr, Cancellation()), mode)
        assertNull(git.resolvePr(plan).resolvedHead)
        assertEquals(plan, git.pausedResolution(pr))
        assertNull(git.resolvePr(plan, resume = true).resolvedHead)
        Files.writeString(root.resolve("file.txt"), "combined")
        git.git("add", "file.txt")
        val result = git.resolvePr(plan, resume = true)
        assertEquals(git.head(), result.resolvedHead)
        assertEquals("feature", git.branch())
        assertNull(git.pausedResolution(pr))
        if (race) {
            git.git("--git-dir=acme/app.git", "update-ref", "refs/heads/feature", pr.baseSha)
            assertFails { git.pushResolution(repo, result, Cancellation()) }
            assertEquals(pr.baseSha, git.git("--git-dir=acme/app.git", "rev-parse", "feature"))
        } else {
            git.pushResolution(repo, result, Cancellation())
            assertEquals(git.head(), git.git("--git-dir=acme/app.git", "rev-parse", "feature"))
        }
    }

    @Test fun `merge pauses and continues before push`() = resolve(ConflictMode.MERGE)
    @Test fun `rebase pauses and continues before leased push`() = resolve(ConflictMode.REBASE)
    @Test fun `a new remote commit blocks rebased push`() = resolve(ConflictMode.REBASE, true)

    @Test fun `abort verifies ownership and restores original checkout`() {
        val (git, pr) = fixture()
        for (mode in ConflictMode.entries) {
            val plan = ResolutionPlan(pr, pr.baseSha, mode)
            assertNull(git.resolvePr(plan).resolvedHead)
            assertFails { git.resolvePr(plan.copy(pr = pr.copy(head = "other")), abort = true) }
            git.resolvePr(plan, abort = true)
            git.requirePublishedCheckout(pr)
            assertFalse(git.dirty())
        }
    }

    @Test fun `unpublished work and stale base block resolution`() {
        val (git, pr) = fixture()
        assertFails { git.fetchConflictBase(Repository(root, "acme", "app"), pr.copy(baseSha = pr.headSha), Cancellation()) }
        Files.writeString(root.resolve("file.txt"), "local edits")
        assertFails { git.resolvePr(ResolutionPlan(pr, pr.baseSha, ConflictMode.MERGE)) }
        assertEquals("local edits", Files.readString(root.resolve("file.txt")))
    }
}
