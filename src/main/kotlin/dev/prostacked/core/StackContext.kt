package dev.prostacked.core

import com.google.gson.JsonObject

/** Another layer of the reviewed PR's stack, pinned to one commit so evidence stays checkable. */
internal data class StackContextLayer(
    val branch: String, val pr: Int?, val title: String, val state: String, val above: Boolean,
    val commit: String?, val base: String? = null, val files: List<String> = emptyList(),
    /** The reviewed branch already contains this commit. */
    val inCheckout: Boolean = false,
    /** The commit includes work that isn't on GitHub yet. */
    val unpublished: Boolean = false,
    val unavailable: String? = null,
) {
    val label get() = pr?.let { "PR #$it ($branch)" } ?: branch
}

/** Bottom to top, without the reviewed layer itself. */
internal data class StackContext(val base: String, val branch: String, val layers: List<StackContextLayer>) {
    val readable get() = layers.filter { it.commit != null }
    val unchecked get() = layers.filter { it.commit == null }.map { "${it.label}: ${it.unavailable}" }
}

/** Where the AI found the change, confirmed to exist at that layer's commit. [fixed] is false when it only belongs there. */
data class StackFinding(val branch: String, val pr: Int?, val path: String, val line: Int, val above: Boolean,
                        val fixed: Boolean, val unpublished: Boolean = false) {
    val label get() = pr?.let { "PR #$it ($branch)" } ?: branch
    val nextStep get() = when {
        !fixed -> "The problem comes from $label, so fix it there and rebase the layers above it."
        above -> "This PR still has the problem if it merges before $label. Leave it if the layers merge together, or fix it here too."
        else -> "Rebase this layer to pick up the fix."
    } + if (fixed && unpublished) " That layer has commits that aren't on GitHub yet." else ""
}

internal const val FIXED_IN_LAYER = "Fixed in another layer"
internal const val BELONGS_IN_LAYER = "Better fixed in another layer"

private const val MAX_LAYER_FILES = 100
private const val MAX_PATCH = 12_000
private const val MAX_PATCHES = 36_000

/**
 * Reads the other layers without switching branches. Missing published commits are fetched without touching
 * remote-tracking branches: a later push with lease relies on them to notice someone else's work.
 */
internal fun loadStackContext(git: GitWorkspace, repo: Repository, stack: PrStack, pr: PullRequest, pulls: List<PullRequest>,
                              token: Cancellation): StackContext? {
    val position = stack.layers.indexOfFirst { it.pr == pr.number }
    if (position < 0 || stack.layers.size < 2) return null
    fun run(vararg args: String) = git.runner.run(git.root, listOf("git") + args, cancellation = token)
    fun commit(ref: String) = run("rev-parse", "--verify", "--quiet", "$ref^{commit}").takeIf { it.code == 0 }?.stdout?.trim()?.ifBlank { null }
    fun contains(tip: String, ancestor: String) = run("merge-base", "--is-ancestor", ancestor, tip).code == 0
    fun published(layer: StackLayer): String? {
        val number = layer.pr ?: return commit("refs/remotes/${repo.remote}/${layer.branch}")
        val sha = pulls.firstOrNull { it.number == number }?.headSha?.ifBlank { null }
            ?: run("ls-remote", repo.remote, "refs/pull/$number/head").takeIf { it.code == 0 }?.stdout?.substringBefore('\t')?.trim()?.ifBlank { null }
            ?: return commit("refs/remotes/${repo.remote}/${layer.branch}")
        return commit(sha) ?: run("fetch", "--quiet", "--no-tags", "--no-write-fetch-head", "--refmap=", repo.remote, "refs/pull/$number/head")
            .let { commit(sha) }
    }
    val tips = stack.layers.map { layer ->
        token.check()
        if (layer.pr == pr.number) return@map pr.headSha to false
        val local = commit("refs/heads/${layer.branch}")
        val remote = published(layer)
        when {
            local == null -> remote to false
            remote == null -> local to true
            // A local branch that is merely behind would hide the newer published work.
            local == remote || contains(remote, local) -> remote to false
            else -> local to true
        }
    }
    val trunk = commit("refs/remotes/${repo.remote}/${stack.base}") ?: commit("refs/heads/${stack.base}")
    val layers = stack.layers.mapIndexedNotNull { index, layer ->
        token.check()
        if (index == position) return@mapIndexedNotNull null
        val (tip, unpublished) = tips[index]
        fun entry(base: String?, files: List<String>, problem: String?) = StackContextLayer(layer.branch, layer.pr, layer.title, layer.state,
            index > position, tip.takeIf { problem == null }, base, files, tip != null && contains(pr.headSha, tip), unpublished, problem)
        if (tip == null) return@mapIndexedNotNull entry(null, emptyList(), "its commits aren't available locally or from ${repo.remote}")
        val parent = tips.take(index).lastOrNull { it.first != null }?.first ?: trunk
        val base = parent?.let { run("merge-base", it, tip).takeIf { result -> result.code == 0 }?.stdout?.trim() }
            ?: return@mapIndexedNotNull entry(null, emptyList(), "its changes could not be compared with the layer below")
        val changed = run("diff", "--no-ext-diff", "--name-only", "-z", base, tip)
        if (changed.code != 0) entry(null, emptyList(), "its changed files could not be read")
        else entry(base, changed.stdout.split('\u0000').filter(String::isNotEmpty), null)
    }
    return StackContext(stack.base, pr.head, layers)
}

/** Layers that touch the commented file come first; the AI should start there. */
internal fun StackContext.describe(path: String): JsonObject = objectOf("base" to base, "reviewedBranch" to branch,
    "otherLayers" to readable.sortedByDescending { path in it.files }.map {
        objectOf("branch" to it.branch, "pr" to it.pr, "title" to it.title, "state" to it.state,
            "position" to if (it.above) "above" else "below", "commit" to it.commit, "changesSince" to it.base,
            "changesCommentedFile" to (path in it.files), "alreadyInReviewedBranch" to it.inCheckout,
            "hasUnpublishedCommits" to it.unpublished,
            "changedFiles" to it.files.sortedByDescending { file -> file == path }.take(MAX_LAYER_FILES), "changedFileCount" to it.files.size)
    }, "unavailableLayers" to unchecked)

/** For providers that can't run Git: what each layer changed in the commented file, within a fixed budget. */
internal fun StackContext.patches(git: GitWorkspace, path: String, token: Cancellation): String {
    var left = MAX_PATCHES
    return readable.filter { path in it.files }.joinToString("") { layer ->
        val patch = git.runner.run(git.root, listOf("git", "diff", "--no-ext-diff", "--no-textconv", layer.base!!, layer.commit!!, "--", path), cancellation = token)
        val text = if (patch.code == 0) patch.stdout else ""
        val shown = text.take(minOf(MAX_PATCH, left)); left -= shown.length
        "\nLAYER ${layer.branch} CHANGES TO $path" + (if (shown.length < text.length) " (shortened)" else "") + ":\n$shown"
    }
}

private const val LAYER_READING = "This PR is one layer of a stack: every layer builds on the one below. Other layers are NOT checked out. " +
    "Read them only at the commits listed in STACK, with git show <commit>:<path> and git diff <changesSince> <commit> -- <path>. Never switch branches. " +
    "Start with layers whose changesCommentedFile is true, then search the others only as far as needed. "

internal fun stackAnalysisPrompt(context: StackContext, path: String, patches: String?): String =
    "\n" + (if (patches == null) LAYER_READING else "This PR is one layer of a stack: every layer builds on the one below. Other layers are not checked out. " +
        "Their changes to the commented file are supplied below; you cannot read anything else in them, so say so if that is not enough. ") +
        "Before recommending a fix, check whether another layer already makes the change the comment asks for, or whether the problem comes from another layer. " +
        "A similar-looking edit is not enough: the layer's code must resolve this specific comment. " +
        "Two more verdicts are available. Use \"$FIXED_IN_LAYER\" only when a layer that is not alreadyInReviewedBranch resolves it. " +
        "Use \"$BELONGS_IN_LAYER\" when the faulty code was introduced by a lower layer and should be fixed there. " +
        "If the fix is in a layer that is alreadyInReviewedBranch, use Already addressed. " +
        "With either new verdict also return \"layer\":{\"branch\":\"exact branch from STACK\",\"path\":\"path in that layer\",\"line\":1}, pointing at the code that proves it. " +
        "Say in the explanation which layer you mean and why.\nSTACK:\n${json.toJson(context.describe(path))}" + patches.orEmpty()

internal fun stackFixPrompt(completed: Boolean): String = "The PR is one layer of a stack; the context file's stack section lists the other layers. " +
    (if (completed) "It also contains their changes to the commented file. " else LAYER_READING.substringAfter("one below. ").replace("STACK", "the stack section")) +
    "BEFORE editing, check whether another layer that is not alreadyInReviewedBranch already resolves this comment. " +
    "If one does, make no edits: finish with status completed, an empty files array, \"fixedInLayer\":\"exact branch name\" added to the receipt, " +
    "and a summary naming the file and line that prove it. Otherwise fix it in the current branch only and omit fixedInLayer. " +
    "Never edit another layer; if the problem is better fixed in one, say so in unresolved. "

/** Turns the AI's claim into a finding only if the cited layer, file and line really exist. */
internal fun stackAssessment(git: GitWorkspace, context: StackContext, assessment: Assessment, claim: JsonObject, token: Cancellation): Assessment {
    val checked = assessment.copy(uncheckedLayers = context.unchecked)
    if (assessment.verdict != FIXED_IN_LAYER && assessment.verdict != BELONGS_IN_LAYER) return checked
    val layer = context.readable.firstOrNull { it.branch == claim.str("branch") }
    val path = claim.str("path"); val line = runCatching { claim.int("line") }.getOrDefault(0)
    val lines = if (layer == null || path.isBlank()) null else
        git.runner.run(git.root, listOf("git", "show", "${layer.commit}:$path"), cancellation = token).takeIf { it.code == 0 }?.stdout?.lineSequence()?.count()
    if (layer == null || lines == null || line !in 1..lines) return checked.copy(verdict = "Needs context",
        explanation = "The AI said another layer covers this, but ProStacked couldn't find the code it cited. Check before relying on it.\n\n" + assessment.explanation)
    val fixed = assessment.verdict == FIXED_IN_LAYER
    // Everything in this layer is already part of the reviewed branch, so there is nothing to pick up.
    if (fixed && layer.inCheckout) return checked.copy(verdict = "Already addressed")
    val finding = StackFinding(layer.branch, layer.pr, path, line, layer.above, fixed, layer.unpublished)
    return checked.copy(verdict = when { !fixed -> BELONGS_IN_LAYER; layer.above -> "Fixed in a layer above"; else -> "Fixed in a layer below" }, layer = finding)
}
