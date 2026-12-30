package dev.prostacked.core

import java.nio.channels.FileChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption

class GitWorkspace(val root: Path, val runner: ProcessRunner) {
    fun git(vararg args: String): String = runner.run(root, listOf("git") + args).checked("Git ${args.firstOrNull().orEmpty()}").trimEnd()
    fun raw(vararg args: String): String = runner.run(root, listOf("git") + args).checked("Git ${args.firstOrNull().orEmpty()}")
    fun branch(): String = git("symbolic-ref", "--quiet", "HEAD").removePrefix("refs/heads/")
    fun head(): String = git("rev-parse", "HEAD")
    fun dirty(): Boolean = git("status", "--porcelain=v1", "--untracked-files=normal").isNotBlank()
    fun ensureClean() { check(!dirty()) { "Your checkout has local changes. Commit or shelve them in the IDE, then retry. No files were discarded." } }
    fun ensureBranch(pr: PullRequest) { check(branch() == pr.head) { "Checkout changed. Check out the PR branch to continue this local action." } }
    fun requirePublishedCheckout(pr: PullRequest) {
        check(branch() == pr.head && head() == pr.headSha) {
            "This action needs ${pr.head} at published commit ${pr.headSha.take(10)}. Inspect local changes and commits, then retry."
        }
    }
    fun branches(): List<String> = git("for-each-ref", "--format=%(refname:lstrip=2)", "refs/heads").lines().filter { it.isNotBlank() }
    fun remotes(): List<String> = git("remote").lines().filter { it.isNotBlank() }
    fun commonDir(): Path = root.resolve(git("rev-parse", "--git-common-dir")).normalize().toAbsolutePath()
    fun gitDir(): Path = root.resolve(git("rev-parse", "--git-dir")).normalize().toAbsolutePath()
    fun activity(): Map<String, Long> = runCatching { reflogActivity(commonDir(), gitDir()) }.getOrDefault(emptyMap())
    /** Local branches, plus [remote]'s remote-tracking branches when given, each with its latest activity. */
    fun branchRefs(remote: String? = null): List<BranchRef> = parseBranchRefs(
        git(*(listOf("for-each-ref", "--format=$BRANCH_REF_FORMAT", "refs/heads") + listOfNotNull(remote?.let { "refs/remotes/$it" })).toTypedArray()),
        remote, activity())
    /** Creates local branches tracking [remote] for names that exist only there; returns the names created. */
    fun trackRemoteBranches(names: List<String>, remote: String): List<String> {
        val local = branches().toSet()
        return names.distinct().filter { it !in local && runner.run(root, listOf("git", "rev-parse", "--verify", "--quiet", "refs/remotes/$remote/$it")).code == 0 }
            .onEach { git("branch", "--track", it, "$remote/$it") }
    }
    fun <T> exclusive(block: () -> T): T = FileChannel.open(commonDir().resolve("prostacked-operation.lock"),
        StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
        val lock = try { channel.tryLock() } catch (_: java.nio.channels.OverlappingFileLockException) { null }
        check(lock != null) { "Another ProStacked operation is running in this clone." }
        lock.use { block() }
    }
    fun checkout(pr: PullRequest, repo: Repository, cancel: Cancellation) = exclusive {
        if (runCatching { branch() }.getOrNull() != pr.head || head() != pr.headSha) {
            ensureClean()
            runner.run(root, listOf("gh", "pr", "checkout", pr.number.toString(), "--repo", repo.slug), cancellation = cancel).checked("Checkout PR #${pr.number}")
        }
        ensureBranch(pr)
        // Divergence is allowed for inspecting local commits, but the published diff is labelled separately.
    }
    /** Switches to the PR's branch and returns its local name. A fork's branch can share a name with one of yours, so only gh picks that one. */
    fun checkoutPull(pr: PullRequest, repo: Repository, cancel: Cancellation): String {
        val local = pr.headRepository.equals(repo.slug, true) && pr.head in branches()
        when {
            local && runCatching { branch() }.getOrNull() == pr.head -> Unit
            local -> checkoutBranch(pr.head)
            else -> exclusive {
                ensureClean()
                runner.run(root, listOf("gh", "pr", "checkout", pr.number.toString(), "--repo", repo.slug), cancellation = cancel).checked("Check out PR #${pr.number}")
            }
        }
        return branch()
    }
    fun checkoutBranch(name: String) = exclusive {
        require(name in branches()) { "Select an existing local branch." }; ensureClean()
        git("switch", "--", name)
    }
    fun validateStack(base: String, layers: List<String>) {
        require(layers.isNotEmpty() && layers.distinct().size == layers.size) { "Select distinct branches in dependency order." }
        require(base !in layers) { "The trunk cannot also be a stack layer." }
        val existing = branches().toSet()
        require((layers + base).all { it in existing }) { "All selections must be existing local branches." }
        (listOf(base) + layers).zipWithNext().forEach { (parent, child) ->
            val result = runner.run(root, listOf("git", "merge-base", "--is-ancestor", parent, child))
            require(result.code == 0) { "$child does not descend from $parent. Rebase/order the branches first; ProStacked will not silently rewrite them." }
        }
    }
}
