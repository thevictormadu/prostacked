package dev.prostacked.core

import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.*

/** Bounded parallel reads; cancellation interrupts outstanding CLI processes through ProcessRunner. */
internal class ParallelReviewReads(private val cancel: Cancellation) : AutoCloseable {
    private val pool = Executors.newFixedThreadPool(4) { task -> Thread(task, "ProStacked review fetch").apply { isDaemon = true } }
    fun <T> submit(read: () -> T): Future<T> = pool.submit(Callable { cancel.check(); read().also { cancel.check() } })
    fun <T> await(read: Future<T>): T {
        while (true) {
            cancel.check()
            try { return read.get(100, TimeUnit.MILLISECONDS) }
            catch (_: TimeoutException) { /* Keep cancellation responsive while another read finishes. */ }
            catch (e: ExecutionException) { throw e.cause ?: e }
        }
    }
    override fun close() { pool.shutdownNow() }
}

/** Loads a published revision pair; independent sections are fetched concurrently without exposing a partial snapshot. */
class ReviewLoader(private val repo: Repository, runner: ProcessRunner, private val cancel: Cancellation = Cancellation()) {
    private val cancellableRunner = object : ProcessRunner() {
        override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                         timeout: Duration, onLine: (String) -> Unit): CommandResult =
            runner.run(root, arguments, input, cancel, timeout, onLine)
    }
    private val api = GitHubGateway(repo.root, cancellableRunner)
    private val git = GitWorkspace(repo.root, cancellableRunner)

    fun pull(number: Int): PullRequest = api.pull(repo, number)

    fun discussion(previous: ReviewSnapshot): ReviewSnapshot = ParallelReviewReads(cancel).use { reads ->
        val number = previous.pr.number
        val pr = reads.submit { api.pull(repo, number) }
        val threads = reads.submit { api.threads(repo, number) }
        val conversation = reads.submit { api.conversation(repo, number) }
        val activity = reads.submit { runCatching { api.activity(repo, number) }.also { cancel.check() } }
        val reviewers = reads.submit { runCatching { reviewerStatuses(api.reviews(repo, number)) }.also { cancel.check() } }
        val latest = reads.await(pr)
        check(latest.headSha == previous.pr.headSha && latest.base == previous.pr.base &&
            (previous.publishedBaseSha == null || latest.baseSha == previous.publishedBaseSha)) {
            "Comment published, but the PR changed. Refresh the review to load its new revision."
        }
        val history = reads.await(activity)
        previous.copy(pr = latest.copy(baseSha = previous.pr.baseSha), threads = reads.await(threads),
            conversation = reads.await(conversation), activity = history.getOrNull() ?: previous.activity,
            activityError = history.exceptionOrNull()?.message, reviewerStatuses = reads.await(reviewers).getOrNull())
    }

    fun load(number: Int, checkoutPr: PullRequest? = null, progress: (String) -> Unit = {}): ReviewSnapshot {
        progress("Fetching pull request details…")
        val remote = checkoutPr ?: api.pull(repo, number)
        require(remote.number == number)
        val localHead = runCatching { git.head() }.getOrDefault("")
        progress("Loading files, comments, checks and activity…")
        val snapshot = ParallelReviewReads(cancel).use { reads ->
            val mergeBase = reads.submit {
                api.api("repos/${repo.slug}/compare/${remote.baseSha}...${remote.headSha}").obj().child("merge_base_commit").str("sha")
                    .also { check(it.isNotBlank()) { "GitHub did not return the PR merge base." } }
            }
            val files = reads.submit { api.files(repo, number, remote.headSha) }
            val threads = reads.submit { api.threads(repo, number) }
            val conversation = reads.submit { api.conversation(repo, number) }
            val checks = reads.submit { api.checks(repo, remote) }
            val activity = reads.submit { runCatching { api.activity(repo, number) }.also { cancel.check() } }
            val reviewers = reads.submit { runCatching { reviewerStatuses(api.reviews(repo, number)) }.also { cancel.check() } }
            val activityResult = reads.await(activity)
            ReviewSnapshot(remote.copy(baseSha = reads.await(mergeBase)), reads.await(files), reads.await(threads),
                reads.await(conversation), reads.await(checks), localHead, activityResult.getOrNull(), activityResult.exceptionOrNull()?.message, remote.baseSha,
                reads.await(reviewers).getOrNull())
        }
        progress("Checking that the pull request is up to date…")
        val latest = api.api("repos/${repo.slug}/pulls/$number").obj()
        check(latest.child("head").str("sha") == remote.headSha && latest.child("base").str("sha") == remote.baseSha &&
            latest.child("head").str("ref") == remote.head && latest.child("base").str("ref") == remote.base) {
            "This pull request changed while it was loading. Retry to load its latest changes."
        }
        cancel.check()
        return snapshot
    }
}
