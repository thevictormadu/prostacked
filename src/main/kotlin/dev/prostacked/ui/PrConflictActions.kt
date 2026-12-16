package dev.prostacked.ui

import com.intellij.openapi.ui.Messages
import dev.prostacked.core.*
import javax.swing.JComponent

internal fun WorkspaceState.conflictStack(pr: PullRequest): PrStack? =
    (stacks + listOfNotNull(stackOrigin)).firstOrNull { stack ->
        stack.layers.any { it.pr == pr.number || (it.pr == null && it.branch == pr.head && pr.headRepository == repository?.slug) }
    }

internal class PrConflictActions(private val service: WorkspaceService, private val panel: JComponent) {
    private val state get() = service.state
    private val project get() = service.project

    fun start() {
        val snapshot = state.snapshot ?: return
        val repo = state.repository ?: return
        if (service.demo || state.busy || !service.checkoutAvailable()) return
        val pr = snapshot.pr.copy(baseSha = snapshot.publishedBaseSha ?: snapshot.pr.baseSha)
        val stack = state.conflictStack(pr)
        service.task("Checking for a paused resolution", {
            val git = service.git(repo)
            if (stack != null) null to stackRebaseInProgress(git, stack)
            else git.pausedResolution(pr) to false
        }) { (paused, pausedStack) ->
            if (paused != null) {
                service.change { it.copy(pausedConflict = paused) }
                openResolver()
            } else if (stack != null) {
                fun openStack() {
                    service.tabs?.openStack(stack, pr.head, service, resolve = true) ?: service.openStack(stack, pr.head)
                }
                if (pausedStack) openStack()
                else service.withReviewCheckout("Resolve stack conflicts") { openStack() }
            } else service.withReviewCheckout("Resolve conflicts") {
                service.task("Fetching ${pr.base}", { token ->
                    checkPublished(repo, pr)
                    service.git(repo).fetchConflictBase(repo, pr, token)
                }) fetched@{ base ->
                    val choice = Messages.showDialog(project,
                        "Update ${pr.head} with ${pr.base} (${base.take(8)}).\n\nMerge preserves existing commits. Rebase rewrites them and requires a protected force push. You can review the result before pushing.",
                        "Resolve conflicts · PR #${pr.number}", arrayOf("Merge", "Rebase", "Cancel"), 2, null)
                    val mode = when (choice) {
                        0 -> ConflictMode.MERGE
                        1 -> ConflictMode.REBASE
                        else -> return@fetched
                    }
                    run(repo, ResolutionPlan(pr, base, mode), resume = false)
                }
            }
        }
    }

    fun openResolver() = service.openConflictTools(panel)

    fun resume(abort: Boolean) {
        val repo = state.repository ?: return
        val plan = state.pausedConflict ?: return
        if (abort && !confirm(project, "Abort ${plan.mode.name.lowercase()}",
                "Discard the in-progress conflict resolutions and restore ${plan.pr.head}?", "Abort")) return
        run(repo, plan, resume = true, abort = abort)
    }

    private fun checkPublished(repo: Repository, pr: PullRequest) {
        val api = service.github(repo)
        check(api.account() == state.account) { "GitHub account changed. Reconnect first." }
        val latest = api.pull(repo, pr.number)
        check(latest.state == "open" && latest.head == pr.head && latest.headSha == pr.headSha &&
            latest.headRepository == pr.headRepository && latest.base == pr.base && latest.baseSha == pr.baseSha &&
            state.conflictStack(pr) == null) { "The PR or stack changed. Refresh before continuing." }
    }

    private fun run(repo: Repository, plan: ResolutionPlan, resume: Boolean, abort: Boolean = false) {
        val pr = plan.pr
        if (state.repository != repo || state.snapshot?.pr?.number != pr.number || !service.checkoutAvailable()) return
        if (!resume && (state.conflictStack(pr) != null || state.snapshot?.pr?.headSha != pr.headSha ||
                state.snapshot?.publishedBaseSha?.let { it != plan.base } == true)) {
            Messages.showWarningDialog(project, "Refresh this PR before resolving conflicts.", "PR changed")
            return
        }
        saveWorkspaceDocuments()
        val verb = if (abort) "Aborting" else if (resume) "Continuing" else "Starting"
        service.task("$verb ${plan.mode.name.lowercase()} for PR #${pr.number}", {
            service.git(repo).resolvePr(plan, resume, abort)
        }, failed = {
            service.task("Checking Git operation", { service.git(repo).pausedResolution(pr) }) { paused ->
                service.change { it.copy(pausedConflict = paused) }
            }
        }) { result ->
            service.change { it.copy(pausedConflict = if (result.resolvedHead == null) plan else null) }
            when {
                result.resolvedHead == null -> openResolver()
                abort -> service.refreshWorktrees()
                else -> offerPush(repo, result)
            }
        }
    }

    private fun offerPush(repo: Repository, result: ResolutionResult) {
        val pr = result.plan.pr
        val rebase = result.plan.mode == ConflictMode.REBASE
        val target = if (repo.slug.equals(pr.headRepository, true)) repo.remote else pr.headRepository
        val warning = if (rebase) "\nThis replaces the published history using --force-with-lease." else ""
        if (!confirm(project, "Conflicts resolved locally",
                "Push ${pr.head} to $target and refresh PR #${pr.number}?$warning\nCancel keeps the commits local.",
                if (rebase) "Push with lease" else "Push")) return
        service.task("Pushing PR #${pr.number}", { token ->
            checkPublished(repo, pr)
            service.git(repo).pushResolution(repo, result, token)
        }) { service.refresh(all = state.pulls.any { it.state != "open" }) }
    }
}
