package dev.prostacked.core

import java.nio.file.Path
import kotlin.system.measureTimeMillis

/** Opt-in read-only benchmark against GitHub, with the requested branch already checked out. */
object ReviewLoadingBenchmark {
    @JvmStatic fun main(args: Array<String>) {
        val root = Path.of(args[0]); val number = args[1].toInt()
        val runner = ProcessRunner(); val api = GitHubGateway(root, runner); val repo = api.repository()
        val git = GitWorkspace(root, runner)
        var oldSnapshot: ReviewSnapshot? = null
        val before = measureTimeMillis {
            val checkout = api.pull(repo, number); git.ensureBranch(checkout)
            val remote = api.pull(repo, number)
            val mergeBase = api.api("repos/${repo.slug}/compare/${remote.baseSha}...${remote.headSha}").obj().child("merge_base_commit").str("sha")
            val pr = remote.copy(baseSha = mergeBase); git.ensureBranch(pr)
            val activity = api.activity(repo, number)
            oldSnapshot = ReviewSnapshot(pr, api.files(repo, number, pr.headSha), api.threads(repo, number), api.conversation(repo, number), api.checks(repo, pr), git.head(), activity)
        }
        var newSnapshot: ReviewSnapshot? = null
        val after = measureTimeMillis {
            val loader = ReviewLoader(repo, runner)
            val checkout = loader.pull(number); git.ensureBranch(checkout)
            newSnapshot = loader.load(number, checkout)
        }
        check(oldSnapshot!!.pr.headSha == newSnapshot!!.pr.headSha)
        check(oldSnapshot!!.files == newSnapshot!!.files)
        check(oldSnapshot!!.threads == newSnapshot!!.threads)
        check(oldSnapshot!!.conversation == newSnapshot!!.conversation)
        check(oldSnapshot!!.localHead == newSnapshot!!.localHead)
        println("PR #$number sequential=$before ms parallel=$after ms; files, threads, conversation and revisions match. Checkout was already current; network timings vary.")
    }
}
