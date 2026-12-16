package dev.prostacked.core

import java.nio.file.Files

internal enum class ConflictMode { MERGE, REBASE }

internal data class ResolutionPlan(val pr: PullRequest, val base: String, val mode: ConflictMode)
internal data class ResolutionResult(val plan: ResolutionPlan, val resolvedHead: String? = null)

internal fun GitWorkspace.fetchConflictBase(repo: Repository, pr: PullRequest, token: Cancellation): String = exclusive {
    requirePublishedCheckout(pr)
    ensureClean()
    check(!operationActive()) { "Finish the current Git operation before resolving this PR." }
    git("check-ref-format", "refs/heads/${pr.base}")
    require(repo.remote in remotes() && !repo.remote.startsWith("-"))
    runner.run(root, listOf("git", "fetch", "--no-tags", repo.remote, "refs/heads/${pr.base}"),
        cancellation = token).checked("Fetch ${pr.base}")
    git("rev-parse", "FETCH_HEAD^{commit}").also {
        check(it == pr.baseSha) { "The base branch changed. Refresh the PR and try again." }
    }
}

private fun GitWorkspace.gitDir() = root.resolve(git("rev-parse", "--absolute-git-dir"))

private fun GitWorkspace.operationActive(): Boolean {
    val dir = gitDir()
    return listOf("MERGE_HEAD", "rebase-merge", "rebase-apply", "CHERRY_PICK_HEAD", "REVERT_HEAD", "sequencer", "BISECT_START")
        .any { Files.exists(dir.resolve(it)) }
}

// Git keeps these files in the individual worktree, including while HEAD is detached.
internal fun GitWorkspace.pausedResolution(pr: PullRequest): ResolutionPlan? {
    val dir = gitDir()
    fun read(name: String) = dir.resolve(name).takeIf { Files.isRegularFile(it) }?.let { Files.readString(it).trim() }
    if (read("MERGE_HEAD") == pr.baseSha && branch() == pr.head && head() == pr.headSha)
        return ResolutionPlan(pr, pr.baseSha, ConflictMode.MERGE)
    if (read("rebase-merge/head-name") == "refs/heads/${pr.head}" &&
        read("rebase-merge/orig-head") == pr.headSha && read("rebase-merge/onto") == pr.baseSha)
        return ResolutionPlan(pr, pr.baseSha, ConflictMode.REBASE)
    return null
}

internal fun GitWorkspace.resolvePr(plan: ResolutionPlan, resume: Boolean = false, abort: Boolean = false): ResolutionResult = exclusive {
    val (pr, base, mode) = plan
    require(base == pr.baseSha && base.matches(Regex("[0-9a-f]{40,64}")))
    val command = if (mode == ConflictMode.MERGE) "merge" else "rebase"
    val args = if (resume || abort) {
        check(pausedResolution(pr) == plan) { "The Git operation changed. Inspect the checkout before continuing." }
        if (!abort && git("ls-files", "-u").isNotEmpty()) return@exclusive ResolutionResult(plan)
        listOf(command, if (abort) "--abort" else "--continue")
    } else {
        requirePublishedCheckout(pr)
        ensureClean()
        check(!operationActive()) { "Another Git operation is in progress." }
        if (mode == ConflictMode.MERGE) listOf("merge", "--no-edit", "--no-autostash", base)
        else listOf("rebase", "--merge", "--no-autostash", "--no-update-refs", base)
    }
    val result = runner.run(root, listOf("git", "-c", "core.editor=true") + args)
    if (!abort && pausedResolution(pr) == plan && git("ls-files", "-u").isNotEmpty())
        return@exclusive ResolutionResult(plan)
    result.checked("Git $command")
    ensureBranch(pr)
    if (abort) requirePublishedCheckout(pr)
    else check(runner.run(root, listOf("git", "merge-base", "--is-ancestor", base, "HEAD")).code == 0) {
        "Verify the resolved branch before pushing."
    }
    ResolutionResult(plan, head())
}

internal fun GitWorkspace.pushResolution(repo: Repository, result: ResolutionResult, token: Cancellation) = exclusive {
    val pr = result.plan.pr
    val sha = requireNotNull(result.resolvedHead)
    ensureBranch(pr)
    check(head() == sha && !operationActive()) { "Checkout changed. Inspect local commits before pushing." }
    val slug = pr.headRepository
    check(slug.isNotBlank()) { "The PR source repository is unavailable." }
    val ref = "refs/heads/${pr.head}"
    git("check-ref-format", ref)
    val candidates = if (slug.equals(repo.slug, true)) listOf(repo.remote) else remotes()
    val remote = candidates.filterNot { it.startsWith("-") }.singleOrNull { name ->
        val target = git("remote", "get-url", "--push", "--all", name).lines().singleOrNull()?.removeSuffix(".git")
        target != null && (target.endsWith("/$slug", true) || target.endsWith(":$slug", true))
    }
    check(remote != null) { "No unique push remote for $slug. Your commits are local. Configure the fork remote or push manually." }
    val lease = if (result.plan.mode == ConflictMode.REBASE) listOf("--force-with-lease=$ref:${pr.headSha}") else emptyList()
    runner.run(root, listOf("git", "push") + lease + listOf(remote, "$sha:$ref"), cancellation = token)
        .checked("Push ${pr.head}")
}
