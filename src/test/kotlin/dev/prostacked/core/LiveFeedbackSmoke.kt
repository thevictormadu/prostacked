package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path

/** Opt-in, read-only live analysis of existing published conversations. Never fixes or publishes. */
object LiveFeedbackSmoke {
    @JvmStatic fun main(args: Array<String>) {
        val root = Path.of(args[0]).toAbsolutePath().normalize(); val number = args[1].toInt()
        val output = Path.of(args[2]); val runner = ProcessRunner(); val git = GitWorkspace(root, runner)
        git.ensureClean()
        val api = GitHubGateway(root, runner); val repo = api.repository(); val account = api.account()
        val snapshot = ReviewLoader(repo, runner).load(number)
        check(snapshot.threads.any { it.comments.isNotEmpty() }) { "The fixture needs existing published review comments." }
        val provider: AiFeedbackProvider = CopilotRunner(root, runner, output.resolve("unused-fix-receipt.json"))
        val results = snapshot.threads.filter { it.comments.isNotEmpty() }.mapIndexed { index, thread ->
            println("Analyzing published thread ${index + 1}/${snapshot.threads.size}: ${thread.path}")
            provider.analyze(snapshot, thread, Cancellation()) { println(it) }
        }
        val drafts = results.mapNotNull { result -> feedbackReplyDraft(account, repo.slug, number,
            snapshot.threads.first { it.id == result.threadId }, result, emptyList()) }
        git.ensureClean(); check(git.head() == snapshot.localHead)
        check(drafts.all { it.state == DraftState.DRAFT && it.aiGenerated && it.kind == DraftKind.REPLY })
        Files.createDirectories(output)
        Files.writeString(output.resolve("feedback-report.json"), json.toJson(objectOf("assessments" to results,
            "privateReplyDrafts" to drafts, "workingTreeUnchanged" to true, "publishedComments" to 0)))
        println("Feedback smoke passed: ${results.size} published threads analyzed, ${drafts.size} private reply drafts; no code changed or comments published.")
    }
}
