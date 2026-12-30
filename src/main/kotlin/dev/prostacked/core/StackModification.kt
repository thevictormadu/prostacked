package dev.prostacked.core

import com.google.gson.JsonParser
import com.sun.jna.NativeLibrary
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.*
import java.nio.file.StandardOpenOption.*
import java.util.UUID

/** A layer may own several original commit ranges after folding; empty sources create an empty layer. */
data class StackEditLayer(val branch: String, val sources: List<String>)
data class StackEditSnapshot(val stack: PrStack, val checkout: String, val catalog: String,
    val heads: Map<String, String>, val bases: Map<String, String>)
data class StackEditPreview(val counts: Map<String, StackLayerCounts>, val heads: Map<String, String>)
private val editJournalJson = com.google.gson.GsonBuilder().serializeNulls().create()
private data class StackEditJournal(val oldCatalog: String, val newCatalog: String, val oldRefs: Map<String, String?>,
    val newRefs: Map<String, String?>, val checkout: String, val finalCheckout: String, val backupPrefix: String, val keepBackup: Boolean = false, val refsOnly: Boolean = false)

/** Uses the same OS lock as gh-stack (flock on Unix, byte-range lock on Windows). */
private fun stackCatalogLock(path: Path): AutoCloseable {
    if (!Files.exists(path)) runCatching { Files.createFile(path) }
    if (System.getProperty("os.name").startsWith("Windows")) {
        val channel = FileChannel.open(path, READ, WRITE)
        val lock = try { channel.tryLock(0, 1, false) } catch (e: Exception) { channel.close(); throw e }
        if (lock == null) { channel.close(); error("Another gh-stack operation is running.") }
        return AutoCloseable { lock.release(); channel.close() }
    }
    val libc = NativeLibrary.getInstance("c")
    val fd = libc.getFunction("open").invokeInt(arrayOf<Any>(path.toString(), 2))
    check(fd >= 0) { "Cannot open the stack operation lock." }
    if (libc.getFunction("flock").invokeInt(arrayOf(fd, 2 or 4)) != 0) {
        libc.getFunction("close").invokeInt(arrayOf(fd)); error("Another gh-stack operation is running.")
    }
    return AutoCloseable { libc.getFunction("flock").invokeInt(arrayOf(fd, 8)); libc.getFunction("close").invokeInt(arrayOf(fd)) }
}

/** Histories are assembled in an owned temporary worktree. No original ref changes before every layer succeeds. */
class StackModification(private val repo: Repository, private val runner: ProcessRunner) {
    private val git = GitWorkspace(repo.root, runner)
    private val common get() = git.commonDir()
    private val journal get() = common.resolve("prostacked-modify.json")
    fun interrupted() = Files.isRegularFile(journal)
    private fun <T> locked(work: () -> T): T = git.exclusive {
        stackCatalogLock(common.resolve("gh-stack-operation.lock")).use {
            stackCatalogLock(common.resolve("gh-stack.lock")).use { work() }
        }
    }
    fun snapshot(stack: PrStack): StackEditSnapshot = locked {
        check(!interrupted()) { "Restore the interrupted stack modification before editing again." }
        ensureIdle()
        git.ensureClean()
        val catalog = Files.readString(common.resolve("gh-stack"))
        val parsed = JsonParser.parseString(catalog).asJsonObject
        val tracked = trackedStack(parsed, stack)
        require(stack.layers.none { it.state == "merged" }) { "Sync the stack to remove merged layers before modifying it." }
        val checkout = git.branch()
        require(checkout in stack.layers.map { it.branch }) { "Check out a layer of this stack first." }
        val names = stack.layers.map { it.branch } + stack.base
        val heads = names.associateWith { git.git("rev-parse", "refs/heads/$it") }
        val bases = tracked.items("branches").mapIndexed { i, b ->
            val branch = b.str("branch")
            val parent = if (i == 0) stack.base else stack.layers[i - 1].branch
            val saved = b.str("base").ifBlank { git.git("merge-base", heads.getValue(parent), heads.getValue(branch)) }
            fun contained(ref: String) = runner.run(repo.root, listOf("git", "merge-base", "--is-ancestor", ref, heads.getValue(branch))).code == 0
            // After a plain git rebase the saved base is stale, but the branch still starts at its parent's tip.
            val base = if (!contained(saved) && contained(heads.getValue(parent))) heads.getValue(parent) else saved
            require(contained(base)) {
                "The saved commit range for $branch is stale. Sync the stack before modifying it."
            }
            branch to base
        }.toMap()
        StackEditSnapshot(stack, checkout, catalog, heads, bases)
    }
    private fun ensureIdle() {
        val gitDir = repo.root.resolve(git.git("rev-parse", "--git-dir"))
        require(listOf("rebase-merge", "rebase-apply", "CHERRY_PICK_HEAD", "MERGE_HEAD", "REVERT_HEAD").none { Files.exists(gitDir.resolve(it)) } &&
            listOf("gh-stack-rebase-state", "gh-stack-modify-state").none { Files.exists(common.resolve(it)) }) {
            "Finish or abort the current Git/stack operation first."
        }
    }
    private fun validate(snapshot: StackEditSnapshot, layers: List<StackEditLayer>) {
        require(layers.isNotEmpty()) { "Keep at least one layer. Use Unstack to remove the entire stack." }
        require(layers.map { it.branch }.distinct().size == layers.size) { "Layer names must be unique." }
        val sources = layers.flatMap { it.sources }
        require(sources.distinct().size == sources.size && sources.all { it in snapshot.bases }) { "An original layer may be used only once." }
        val existing = git.branches().toSet()
        layers.forEach { layer ->
            require(layer.branch != snapshot.stack.base && !layer.branch.startsWith('-') && layer.branch != "HEAD") { "Choose a valid layer name." }
            git.git("check-ref-format", "refs/heads/${layer.branch}")
            require(layer.branch !in existing || layer.branch in layer.sources) { "Branch ${layer.branch} already exists. Choose a new name." }
        }
        val foreign = git.git("worktree", "list", "--porcelain").split("\n\n").filterNot { it.startsWith("worktree ${repo.root.toRealPath()}\n") }
        require(foreign.none { block -> snapshot.stack.layers.any { block.lineSequence().contains("branch refs/heads/${it.branch}") } }) {
            "A stack layer is checked out in another worktree. Close that checkout before using the native editor."
        }
    }
    private fun unchanged(snapshot: StackEditSnapshot) {
        check(Files.readString(common.resolve("gh-stack")) == snapshot.catalog && snapshot.heads.all { (name, sha) ->
            runCatching { git.git("rev-parse", "refs/heads/$name") }.getOrNull() == sha
        }) { "The stack changed while the dialog was open. Reopen Modify stack." }
    }
    fun preview(snapshot: StackEditSnapshot, layers: List<StackEditLayer>, token: Cancellation): StackEditPreview = locked {
        validate(snapshot, layers); unchanged(snapshot)
        stage(snapshot, layers, token, {})
    }
    private fun stage(snapshot: StackEditSnapshot, layers: List<StackEditLayer>, token: Cancellation, progress: (String) -> Unit,
                      start: String = snapshot.heads.getValue(snapshot.stack.base)): StackEditPreview {
        val directory = Files.createTempDirectory("prostacked-modify-")
        val worktree = directory.resolve("checkout")
        var added = false
        fun run(vararg args: String): String = runner.run(worktree, listOf("git") + args, cancellation = token).checked("Prepare stack layer").trimEnd()
        try {
            runner.run(repo.root, listOf("git", "worktree", "add", "--detach", worktree.toString(), start), cancellation = token).checked("Prepare isolated stack checkout")
            added = true
            var parent = start
            val heads = linkedMapOf<String, String>()
            val counts = linkedMapOf<String, StackLayerCounts>()
            layers.forEach { layer ->
                token.check(); progress("Preparing ${layer.branch}")
                run("checkout", "--detach", parent)
                // A contiguous fold can advance the target directly, preserving commit IDs and signatures.
                var at = parent
                val contiguous = layer.sources.isNotEmpty() && snapshot.bases.getValue(layer.sources.first()) == parent &&
                    layer.sources.zipWithNext().all { (lower, upper) -> snapshot.heads.getValue(lower) == snapshot.bases.getValue(upper) }
                if (contiguous) {
                    val tip = snapshot.heads.getValue(layer.sources.last())
                    if (layer.sources.size > 1) require(run("rev-list", "--merges", "$parent..$tip").isBlank()) {
                        "Rebase the layers to a linear history before folding."
                    }
                    run("checkout", "--detach", tip)
                } else layer.sources.dropWhile { source ->
                    // Keep the identity of leading commits that already sit in the right place.
                    (snapshot.bases.getValue(source) == at).also { if (it) at = snapshot.heads.getValue(source) }
                }.also { if (at != parent) run("checkout", "--detach", at) }.forEach { source ->
                    val range = "${snapshot.bases.getValue(source)}..${snapshot.heads.getValue(source)}"
                    require(run("rev-list", "--merges", range).isBlank()) { "Layer $source contains merge commits. Rebase it to a linear history before restructuring." }
                    val commits = run("rev-list", "--reverse", "--topo-order", range).lines().filter(String::isNotBlank)
                    commits.forEach { sha ->
                        val result = runner.run(worktree, listOf("git", "cherry-pick", "--keep-redundant-commits", sha), cancellation = token)
                        check(result.code == 0) { "${layer.branch} conflicts with the layer beneath it. Original branches are unchanged. Adjust the order or resolve the dependency first.\n${result.stderr.ifBlank { result.stdout }.take(1200)}" }
                    }
                }
                val head = run("rev-parse", "HEAD")
                heads[layer.branch] = head
                counts[layer.branch] = GitWorkspace(worktree, runner).layerCounts(parent, head, token)
                parent = head
            }
            return StackEditPreview(counts, heads)
        } finally {
            if (added || Files.exists(worktree)) runner.run(repo.root, listOf("git", "worktree", "remove", "--force", worktree.toString())).checked("Clean up isolated stack checkout")
            Files.deleteIfExists(directory)
        }
    }
    fun apply(snapshot: StackEditSnapshot, layers: List<StackEditLayer>, token: Cancellation, progress: (String) -> Unit): PrStack = locked {
        check(!interrupted()) { "Restore the interrupted modification first." }
        ensureIdle(); git.ensureClean(); validate(snapshot, layers); unchanged(snapshot)
        require(git.branch() == snapshot.checkout) { "The checkout changed. Reopen Modify stack." }
        val prepared = stage(snapshot, layers, token, progress)
        unchanged(snapshot); git.ensureClean(); validate(snapshot, layers); token.check()
        require(git.branch() == snapshot.checkout) { "The checkout changed during preview. Reopen Modify stack." }
        val catalog = JsonParser.parseString(snapshot.catalog).asJsonObject
        val tracked = catalog.items("stacks").single { it.items("branches").map { b -> b.str("branch") } == snapshot.stack.layers.map { l -> l.branch } && it.child("trunk").str("branch") == snapshot.stack.base }
        val originals = tracked.items("branches").associateBy { it.str("branch") }
        var parent = snapshot.heads.getValue(snapshot.stack.base)
        tracked.add("branches", json.toJsonTree(layers.map { layer ->
            val source = layer.sources.firstOrNull { it == layer.branch } ?: layer.sources.firstOrNull()
            val branch = source?.let { originals.getValue(it).deepCopy() } ?: objectOf()
            branch.addProperty("branch", layer.branch); branch.addProperty("base", parent)
            // A renamed branch requires a new PR when it is next published.
            if (source != layer.branch) branch.remove("pullRequest")
            parent = prepared.heads.getValue(layer.branch)
            branch
        }))
        val renamedSources = layers.mapNotNull { layer -> layer.sources.singleOrNull()?.takeIf { it != layer.branch } }.toSet()
        val changedNames = snapshot.heads.keys + layers.map { it.branch }
        val oldRefs = changedNames.associateWith { snapshot.heads[it] }
        val newRefs = changedNames.associateWith { name ->
            prepared.heads[name] ?: if (name in renamedSources) null else snapshot.heads[name]
        }
        val target = layers.firstOrNull { snapshot.checkout in it.sources }?.branch ?: layers.last().branch
        val backupPrefix = "refs/prostacked/modify/${UUID.randomUUID()}"
        val folding = layers.any { it.sources.size > 1 }
        oldRefs.filterValues { it != null }.forEach { (name, sha) -> git.git("update-ref", "$backupPrefix/$name", sha!!) }
        val saved = StackEditJournal(snapshot.catalog, json.toJson(catalog), oldRefs, newRefs, snapshot.checkout, target,
            backupPrefix, keepBackup = folding)
        commit(saved, progress)
        if (folding) progress("Original branch tips saved under $backupPrefix/")
        progress("Stack modified. Push the stack to update GitHub. Dropped branches and their PRs were kept.")
        snapshot.stack.copy(locallyModified = true, layers = layers.map { edited ->
            snapshot.stack.layers.firstOrNull { it.branch == edited.branch } ?: StackLayer(edited.branch, null)
        })
    }
    private fun commit(saved: StackEditJournal, progress: (String) -> Unit) {
        atomicWrite(journal, editJournalJson.toJson(saved))
        try {
            // Ignore cancellation only for the short, journalled commit/restore section.
            progress("Applying prepared layers")
            // A restore launched on the base or an unrelated branch never needs to switch it.
            val switchCheckout = saved.checkout in saved.oldRefs
            if (switchCheckout) git.git("switch", "--detach", saved.oldRefs.getValue(saved.checkout)!!)
            updateRefs(saved.oldRefs, saved.newRefs)
            if (!saved.refsOnly) atomicWrite(common.resolve("gh-stack"), saved.newCatalog)
            if (switchCheckout) {
                if (saved.keepBackup) git.git("switch", "--no-overwrite-ignore", "--", saved.finalCheckout)
                else git.git("switch", "--", saved.finalCheckout)
            }
            finish(saved)
        } catch (error: Throwable) {
            runCatching { restore(saved) }.onFailure { error.addSuppressed(it) }
            throw error
        }
    }

    private fun checkRestoreReady() {
        check(!interrupted()) { "Restore the interrupted stack modification first." }
        ensureIdle()
        git.ensureClean()
    }

    internal fun previewRestore(stack: PrStack, token: Cancellation): StackRestorePlan = locked {
        checkRestoreReady()
        git.remoteRestorePlan(repo, stack, token)
    }

    internal fun prepareBranches(base: String, names: List<String>, replay: StackReplay, token: Cancellation): Unit = locked {
        checkRestoreReady()
        fun verify() {
            check(git.composerReplay(base, names, token, replay.backup) == replay) { "Branches changed. Reopen the stack preview." }
        }
        verify()
        val staged = stage(replay.snapshot, replay.edits, token, {})
        checkRestoreReady()
        verify()
        val before = replay.snapshot.heads.filterKeys { it in staged.heads }
        token.check()
        backUp(before, replay.backup)
        val checkout = replay.snapshot.checkout
        commit(StackEditJournal("", "", before, staged.heads, checkout, checkout, replay.backup,
            keepBackup = true, refsOnly = true)) {}
    }

    private fun backUp(before: Map<String, String>, prefix: String) {
        val backups = before.entries.joinToString("") { (name, sha) -> "create $prefix/$name $sha\n" }
        runner.run(repo.root, listOf("git", "update-ref", "--stdin"), input = backups).checked("Back up local stack")
    }

    internal fun restoreRemote(plan: StackRestorePlan, token: Cancellation): Map<String, String> = locked {
        check(plan.allowed) { "Resolve the blocked layers before restoring." }
        checkRestoreReady()
        val current = git.remoteRestorePlan(repo, plan.stack, token, plan.backup)
        check(current == plan) { "The stack changed since preview. Reopen Restore stack from remote." }
        val staged = plan.replay?.let { stage(it.snapshot, it.edits, token, {}, it.start ?: it.snapshot.heads.getValue(it.snapshot.stack.base)) }
        if (staged != null) check(git.remoteRestorePlan(repo, plan.stack, token, plan.backup) == plan) {
            "The stack changed during replay. Reopen Repair stack."
        }
        val catalog = JsonParser.parseString(plan.catalog).asJsonObject
        trackedStack(catalog, plan.stack).items("branches").takeLast(plan.layers.size).forEachIndexed { i, branch ->
            branch.addProperty("base", if (staged != null && i > 0)
                staged.heads.getValue(plan.layers[i - 1].name) else plan.layers[i].parent)
        }
        val before = plan.layers.associate { it.name to it.local }
        val after = staged?.heads ?: plan.layers.associate { it.name to it.remote }
        val saved = StackEditJournal(plan.catalog, json.toJson(catalog), before, after, plan.checkout,
            plan.checkout, plan.backup, keepBackup = true)
        checkRestoreReady()
        check(git.branch() == plan.checkout && Files.readString(common.resolve("gh-stack")) == plan.catalog) {
            "Checkout or stack tracking changed. Reopen the preview."
        }
        token.check()
        backUp(before, plan.backup)
        commit(saved) {}
        // Layers that were never pushed stay local; Push stack publishes them.
        after.filter { (name, sha) -> plan.layers.single { it.name == name }.let { it.published && it.remote != sha } }
    }

    internal fun pushRepair(plan: StackRestorePlan, changed: Map<String, String>, token: Cancellation): String = locked {
        require(plan.replay != null && changed.isNotEmpty() && plan.remoteName == repo.remote)
        checkRestoreReady()
        require(changed.keys.all { it in plan.replay.rewritten }) { "Unexpected branch in repair push." }
        val published = plan.layers.filter { it.published }
        require(changed.keys.all { name -> published.any { it.name == name } }) { "Unexpected branch in repair push." }
        val leases = published.map { layer ->
            val expected = changed[layer.name] ?: layer.remote
            check(git.git("rev-parse", "--verify", "refs/heads/${layer.name}") == expected) { "Local branches changed. Review the stack again." }
            "--force-with-lease=refs/heads/${layer.name}:${layer.remote}"
        }
        val refs = changed.map { (name, sha) -> "$sha:refs/heads/$name" }
        val remoteHeads = git.git("ls-remote", "--heads", repo.remote, *(
            listOf(plan.stack.base) + published.map { it.name }).map { "refs/heads/$it" }.toTypedArray())
            .lines().associate { it.substringAfter('\t') to it.substringBefore('\t') }
        check(plan.replay.snapshot.heads.filterKeys { name -> name == plan.stack.base || published.any { it.name == name } }
            .all { (name, sha) -> remoteHeads["refs/heads/$name"] == sha }) {
            "Remote branches changed. Nothing pushed. Review the stack again."
        }
        runner.run(repo.root, listOf("git", "push", "--atomic", "--no-follow-tags") + leases + repo.remote + refs,
            cancellation = token).checked("Push repaired stack")
        "Pushed ${changed.size} repaired layer(s) to ${repo.remote}."
    }

    fun restoreInterrupted(): Unit = locked {
        require(interrupted()) { "There is no interrupted modification." }
        restore(editJournalJson.fromJson(Files.readString(journal), StackEditJournal::class.java))
    }
    private fun restore(saved: StackEditJournal) {
        git.ensureClean()
        val catalog = if (saved.refsOnly) saved.oldCatalog else Files.readString(common.resolve("gh-stack"))
        check(catalog == saved.oldCatalog || catalog == saved.newCatalog) { "Stack metadata changed after modification. Recovery data was retained at $journal." }
        val refs = saved.oldRefs.keys.associateWith { runCatching { git.git("rev-parse", "--verify", "refs/heads/$it") }.getOrNull() }
        check(refs == saved.oldRefs || refs == saved.newRefs) { "Branches changed after modification. Recovery data was retained at $journal." }
        val original = saved.oldRefs[saved.checkout]
        if (original != null) git.git("switch", "--detach", original)
        else check(git.branch() !in saved.oldRefs) { "Switch back to ${saved.checkout} before restoring the interrupted operation." }
        updateRefs(refs, saved.oldRefs)
        if (!saved.refsOnly) atomicWrite(common.resolve("gh-stack"), saved.oldCatalog)
        if (original != null) git.git("switch", "--", saved.checkout)
        finish(saved)
    }
    private fun finish(saved: StackEditJournal) {
        if (!saved.keepBackup) runCatching { git.git("for-each-ref", "--format=%(refname)", saved.backupPrefix).lines().filter(String::isNotBlank).forEach { git.git("update-ref", "-d", it) } }
        Files.deleteIfExists(journal)
    }
    private fun updateRefs(before: Map<String, String?>, after: Map<String, String?>) {
        val transaction = buildString {
            append("start\n")
            before.forEach { (name, old) ->
                val new = after[name]
                when {
                    old == new -> if (old != null) append("verify refs/heads/$name $old\n")
                    old == null -> append("create refs/heads/$name $new\n")
                    new == null -> append("delete refs/heads/$name $old\n")
                    else -> append("update refs/heads/$name $new $old\n")
                }
            }
            append("prepare\ncommit\n")
        }
        runner.run(repo.root, listOf("git", "update-ref", "--stdin"), input = transaction).checked("Apply stack references")
    }
    private fun atomicWrite(path: Path, content: String) {
        val temporary = Files.createTempFile(path.parent, ".prostacked-", ".tmp")
        try { Files.writeString(temporary, content); Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING) }
        finally { Files.deleteIfExists(temporary) }
    }
}
