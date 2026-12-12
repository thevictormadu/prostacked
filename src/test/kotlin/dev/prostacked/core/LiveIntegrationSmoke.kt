package dev.prostacked.core

import java.nio.file.Files
import java.nio.file.Path

/** Opt-in live check. Reads GitHub, invokes Copilot, and saves private drafts; never publishes comments. */
object LiveIntegrationSmoke {
    @JvmStatic fun main(args: Array<String>) {
        require(args.size in 3..4) { "Expected repository root, PR number, private report directory, and optional context file" }
        val root = Path.of(args[0]).toAbsolutePath().normalize()
        val number = args[1].toInt(); val output = Path.of(args[2]).toAbsolutePath()
        val runner = ProcessRunner(); val git = GitWorkspace(root, runner); git.ensureClean()
        val api = GitHubGateway(root, runner); val repo = api.repository(); val account = api.account()
        val pr = api.pull(repo, number); git.ensureBranch(pr)
        check(git.head() == pr.headSha) { "Check out the published PR head before testing." }
        val stacks = StackGateway(repo, runner, api).remote()
        val snapshot = ReviewSnapshot(pr, api.files(repo, number, pr.headSha), api.threads(repo, number),
            api.conversation(repo, number), api.checks(repo, pr), git.head(), api.activity(repo, number))
        println("Connected as $account to ${repo.slug}; PR #$number: ${snapshot.files.size} files, ${snapshot.checks.size} checks, ${stacks.size} stacks")
        val policy = ReviewPreferences(architecture = "Feature-based / vertical slices",
            customInstructions = "This is a deliberately defective integration fixture. Review actual defects normally; explain arithmetic, input validation, and idempotency errors with concrete examples.")
        val drafts = CopilotRunner(root, runner, output.resolve("fix-receipt.json"), policy,
            CopilotOptions(maxFindings = 8, timeoutMinutes = 5), attachment = args.getOrNull(3)?.let { ReviewAttachment.read(Path.of(it)) }).review(snapshot, account, repo, Cancellation()) { println(it) }
        git.ensureClean(); check(git.head() == pr.headSha)
        check(drafts.all { it.aiGenerated && it.state == DraftState.DRAFT })
        val store = ReviewStore(output.resolve("drafts"))
        drafts.forEach(store::save)
        check(store.list(account, repo.slug, number).map { it.id }.containsAll(drafts.map { it.id }))
        Files.createDirectories(output)
        Files.writeString(output.resolve("report.json"), json.toJson(objectOf("repo" to repo.slug, "pr" to number,
            "head" to pr.headSha, "files" to snapshot.files, "checks" to snapshot.checks,
            "stackNumbers" to stacks.map { it.number }, "draftCount" to drafts.size,
            "drafts" to drafts, "workingTreeUnchanged" to true, "publishedComments" to 0)))
        println("Live review complete: ${drafts.size} private AI drafts; working tree unchanged. Report: ${output.resolve("report.json")}")
    }
}
