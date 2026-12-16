package dev.prostacked.core

import com.google.gson.JsonObject

data class StackPrunePreview(val heads: Map<String, String> = emptyMap(), val blocker: String? = null) {
    val allowed get() = heads.isNotEmpty() && blocker == null
}

private fun GitHubGateway.prunePulls(repo: Repository, numbers: List<Int>, token: Cancellation): JsonObject {
    val fields = numbers.joinToString(" ") { "pr$it:pullRequest(number:$it){state headRefName headRefOid headRepository{nameWithOwner}}" }
    token.check()
    val result = graphql("query(\$owner:String!,\$name:String!){repository(owner:\$owner,name:\$name){$fields}}",
        objectOf("owner" to repo.owner, "name" to repo.name)).child("repository")
    token.check()
    return result
}

private fun GitWorkspace.localBranchTips() =
    raw("for-each-ref", "--format=%(refname:lstrip=2)%09%(objectname)", "refs/heads")
        .lineSequence().filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t') }

private fun JsonObject.matchesLocalTip(name: String, tip: String) =
    str("headRefName") == name && str("headRefOid") == tip

/** gh stack sync --prune accepts no branch allowlist. A single uncertain target disables the entire option. */
internal fun stackPrunePreview(stack: PrStack, actual: JsonObject, repo: Repository, git: GitWorkspace,
                               github: GitHubGateway, token: Cancellation): StackPrunePreview {
    if (stack.locallyModified) return StackPrunePreview(blocker = "Push the modified stack before pruning.")
    val branches = actual.items("branches")
    val numbers = stack.layers.mapNotNull { it.pr }.distinct()
    if (numbers.isEmpty()) return StackPrunePreview()
    val prs = github.prunePulls(repo, numbers, token)
    val local = git.localBranchTips()
    val inUse = git.worktrees().mapNotNull { it.branch }.toSet()
    val heads = linkedMapOf<String, String>()
    stack.layers.forEachIndexed { index, layer ->
        val name = layer.branch
        val tip = local[name] ?: return@forEachIndexed
        val tracked = branches[index]
        if (layer.pr == null && !tracked.bool("isMerged") && tracked.child("pr").int("number") == 0) return@forEachIndexed
        val pr = prs.child("pr${layer.pr}")
        if (layer.pr == null || tracked.child("pr").int("number") != layer.pr ||
            pr.str("headRefName") != name || pr.str("state").isBlank() || name == stack.base ||
            (tracked.bool("isMerged") && pr.str("state") != "MERGED")) {
            return StackPrunePreview(blocker = "Cannot verify $name against its pull request.")
        }
        // An open PR can merge while gh is fetching. Do not expose unpublished tips to --prune.
        if (!pr.matchesLocalTip(name, tip)) return StackPrunePreview(blocker = "$name differs from its PR. Check for unpublished commits.")
        if (pr.str("state") != "MERGED") return@forEachIndexed
        if (name in inUse) return StackPrunePreview(blocker = "$name is checked out in a working tree.")
        heads[name] = tip
    }
    return StackPrunePreview(heads)
}

internal data class MergePrunePlan(
    val preview: StackPrunePreview,
    val numbers: Map<String, Int> = emptyMap(),
    val switchFrom: String? = null,
    val base: String? = null,
    val skipped: List<String> = emptyList(),
)

/** Merge cleanup can skip individual layers. Only the reviewed local tips are candidates. */
internal class MergePruning(private val repo: Repository, private val git: GitWorkspace, private val github: GitHubGateway) {
    fun preview(layers: List<StackLayer>, base: String, token: Cancellation): MergePrunePlan {
        val local = git.localBranchTips()
        val numbers = layers.filter { it.branch in local && it.branch != base && it.state != "merged" && it.pr != null }
            .associate { it.branch to requireNotNull(it.pr) }
        if (numbers.isEmpty()) return MergePrunePlan(StackPrunePreview(blocker = "No local branches in this merge."))
        val prs = github.prunePulls(repo, numbers.values.toList(), token)
        val checkout = git.branch()
        val worktrees = git.worktrees()
        val heads = linkedMapOf<String, String>()
        val skipped = mutableListOf<String>()
        for ((name, number) in numbers) {
            val pr = prs.child("pr$number")
            val tip = local.getValue(name)
            val reason = when {
                pr.str("state") != "OPEN" -> "PR is no longer open"
                !pr.child("headRepository").str("nameWithOwner").equals(repo.slug, true) -> "different or unknown source repository"
                !pr.matchesLocalTip(name, tip) -> "local changes or unpublished commits"
                worktrees.any { it.branch == name && !sameWorktreePath(it.path, repo.root) } -> "in another worktree"
                name == checkout && (base !in local || worktrees.any { it.branch == base }) -> "cannot switch to $base"
                name == checkout && git.dirty() -> "working tree has changes"
                else -> null
            }
            if (reason == null) heads[name] = tip else skipped.add("Keep $name ($reason)")
        }
        return MergePrunePlan(StackPrunePreview(heads), numbers.filterKeys { it in heads },
            checkout.takeIf { it in heads }, base, skipped)
    }

    /** Called under the workspace lock only after the merge command succeeds. */
    fun finish(plan: MergePrunePlan, token: Cancellation): List<String> {
        if (!plan.preview.allowed) return emptyList()
        val prs = github.prunePulls(repo, plan.numbers.values.toList(), token)
        return plan.preview.heads.map { (name, tip) ->
            val number = plan.numbers.getValue(name)
            val pr = prs.child("pr$number")
            token.check()
            if (pr.str("state") != "MERGED") return@map "Kept $name. GitHub has not confirmed the merge of #$number."
            if (!pr.matchesLocalTip(name, tip) || !pr.child("headRepository").str("nameWithOwner").equals(repo.slug, true))
                return@map "Kept $name. The PR source changed."
            runCatching {
                check(name != plan.base && git.localBranchTips()[name] == tip) { "Local branch changed." }
                if (git.branch() == name) {
                    val base = requireNotNull(plan.base)
                    check(plan.switchFrom == name && base in git.branches()) { "Checkout changed." }
                    git.ensureClean()
                    git.git("switch", "--no-guess", "--no-overwrite-ignore", "--", base)
                }
                check(git.worktrees().none { it.branch == name }) { "Branch is in use." }
                token.check()
                // Compare-and-delete also protects a new commit made after the worktree check.
                git.git("update-ref", "--no-deref", "-d", "refs/heads/$name", tip)
                "Deleted local branch $name."
            }.getOrElse { "Kept $name. ${it.message}" }
        }
    }
}
