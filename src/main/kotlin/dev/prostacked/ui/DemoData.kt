package dev.prostacked.ui

import dev.prostacked.core.*
import java.nio.file.Path

internal object DemoData {
    /** Shows a sample finding from another layer, preferring one above the reviewed PR. */
    fun stackAssessment(thread: ReviewThread, pr: PullRequest, stack: PrStack): Assessment? {
        val position = stack.layers.indexOfFirst { it.pr == pr.number }
        val index = if (position < stack.layers.lastIndex) position + 1 else position - 1
        val layer = stack.layers.getOrNull(index) ?: return null
        val above = index > position; val line = thread.line ?: 1
        return Assessment(thread.id, if (above) "Fixed in a layer above" else "Fixed in a layer below",
            "Sample result: the request is checked for null in ${layer.pr?.let { "PR #$it" } ?: layer.branch}, before its fields are accessed.",
            listOf("${thread.path}:$line"), layer = StackFinding(layer.branch, layer.pr, thread.path, line, above, fixed = true))
    }
    val pausedStack = PrStack(null, "main", listOf(StackLayer("demo/rebase-base", null), StackLayer("demo/rebase-recovery", null), StackLayer("demo/rebase-tip", null)))
    val before = """namespace Demo;

public sealed class AuthService
{
    public string Register(RegisterRequest request)
    {
        return request.Email;
    }
}
"""
    val after = """namespace Demo;

public sealed class AuthService
{
    public string Register(RegisterRequest request)
    {
        // Normalize the email before saving.
        var email = request.Email.Trim();
        return email.ToLowerInvariant();
    }
}
"""
    private val patch = "@@ -1,9 +1,11 @@\n namespace Demo;\n \n public sealed class AuthService\n {\n     public string Register(RegisterRequest request)\n     {\n-        return request.Email;\n+        // Normalize the email before saving.\n+        var email = request.Email.Trim();\n+        return email.ToLowerInvariant();\n     }\n }"
    fun state(root: Path): WorkspaceState {
        val repo = Repository(root, "demo", "acme")
        val prs = listOf(
            PullRequest(142, "Add authentication API", "Adds registration and email normalization.\n\nPart of the authentication stack.", "you", "feature/auth-api", "feature/database", "demo-head", "demo-base", "open", false, "https://github.com/demo/acme/pull/142", "DEMO142", repo.slug, mergeable = "blocked", reviewDecision = "CHANGES_REQUESTED", checksStatus = "FAILURE", createdAt = "2026-12-10T10:00:00Z", updatedAt = "2026-12-12T09:00:00Z", commentCount = 4, labels = listOf("backend"), assignees = listOf("you")),
            PullRequest(141, "Create user database schema", "Adds the user schema.", "alex", "feature/database", "main", "demo-db", "demo-main", "open", false, "https://github.com/demo/acme/pull/141", "DEMO141", repo.slug, mergeable = "clean", reviewDecision = "APPROVED", checksStatus = "SUCCESS", requestedReviewers = listOf("you"), createdAt = "2026-12-09T10:00:00Z", updatedAt = "2026-12-11T09:00:00Z", commentCount = 2, labels = listOf("database"), assignees = listOf("alex")),
            PullRequest(143, "Build sign-up screen", "Adds the registration screen.", "you", "feature/signup", "feature/auth-api", "demo-ui", "demo-head", "open", true, "https://github.com/demo/acme/pull/143", "DEMO143", repo.slug, createdAt = "2026-12-11T10:00:00Z", updatedAt = "2026-12-10T09:00:00Z", commentCount = 0, labels = listOf("frontend"), assignees = listOf("you")),
            PullRequest(140, "Preserve sign-in sessions when the application restarts", "Persists the signed-in session.", "sam", "fix/session", "main", "demo-session", "demo-main", "merged", false, "https://github.com/demo/acme/pull/140", "DEMO140", repo.slug, createdAt = "2026-12-08T10:00:00Z", updatedAt = "2026-12-09T09:00:00Z", commentCount = 6, labels = listOf("bug")),
            PullRequest(139, "Explore an alternative registration flow", "Superseded by the authentication stack.", "alex", "experiment/registration", "main", "demo-experiment", "demo-main", "closed", false, "https://github.com/demo/acme/pull/139", "DEMO139", repo.slug, createdAt = "2026-12-07T10:00:00Z", updatedAt = "2026-12-08T09:00:00Z", commentCount = 1)
        )
        return WorkspaceState(repo, "you", prs, listOf(PrStack(12, "main", listOf(StackLayer("feature/database", 141, "open", "Create user database schema"), StackLayer("feature/auth-api", 142, "open", "Add authentication API"), StackLayer("feature/signup", 143, "draft", "Build sign-up screen"))), pausedStack),
            branch = "main", message = "DEMO · Sample data only. Click a PR to explore the review UI.")
    }
    fun layerDetails(layer: StackLayer, index: Int, pr: PullRequest?) = StackLayerDetails(layer, pr?.draft, 12 + index * 9, index,
        pr?.checksStatus.orEmpty(), index == 0, StackLayerCounts(index + 2, index + 1),
        mergeState = pr?.mergeable.orEmpty(), reviewDecision = pr?.reviewDecision.orEmpty())
    /** A sample follow-up: the first private finding looks fixed, the rest are open, and one conversation is half done. */
    fun findingChecks(snapshot: ReviewSnapshot, earlier: List<EarlierFinding>): List<FindingCheck> =
        snapshot.threads.filterNot { it.resolved }.take(1).map { thread ->
            val anchor = LineAnchor(snapshot.pr.headSha, thread.path, thread.side, thread.startLine ?: 1, thread.line ?: 1)
            FindingCheck(EarlierFinding("demo-published", anchor, thread.comments.first().body, EarlierState.PUBLISHED, thread), FindingStatus.PARTLY,
                "The request is checked for null, but a null `Email` still reaches the normalization.", "${thread.path}:${thread.line}",
                reply = "Thanks, the null request is handled now. A null email still gets through, could we check that too?")
        } + earlier.filter { it.state == EarlierState.PRIVATE }.mapIndexed { index, finding ->
            if (index == 0) FindingCheck(finding, FindingStatus.ADDRESSED, "The change now meets the PR requirements.", "${finding.anchor.path}:${finding.anchor.endLine}")
            else FindingCheck(finding, FindingStatus.NOT_ADDRESSED, "Nothing relevant changed since the last review.", "${finding.anchor.path}:${finding.anchor.endLine}", finding.anchor)
        }
    fun snapshot(pr: PullRequest) = ReviewSnapshot(pr,
        listOf(ChangedFile("src/AuthService.cs", null, "modified", 3, 1, patch),
            ChangedFile("tests/AuthServiceTests.cs", null, "added", 3, 0, "@@ -0,0 +1,3 @@\n+// Registration regression coverage\n+// Reject null requests before normalization.\n+// Add additional cases here."),
            ChangedFile("docs/authentication.md", null, "added", 2, 0, "@@ -0,0 +1,2 @@\n+# Authentication\n+Registration normalizes the email address.")),
        listOf(ReviewThread("demo-thread", "src/AuthService.cs", 8, 7, DiffSide.RIGHT, false, false,
            listOf(ReviewComment(1, "demo-comment", "alex", "What happens when request or Email is null? Could we validate the input before normalizing it?", "", "2026-12-12")))),
        listOf(ReviewComment(2, "demo-general", "sam", "The stack looks good. Please add the null-input regression test before merging.", "", "2026-12-12")),
        listOf(CheckResult("Unit tests", "completed", if (pr.checksStatus == "SUCCESS") "success" else "failure", "", if (pr.checksStatus == "SUCCESS") "All unit tests passed." else "AuthServiceTests.NullRequest fails with NullReferenceException."), CheckResult("Build", "completed", "success", "", "Build completed successfully.")), pr.headSha,
        activity = listOf(
            PullRequestActivity("demo-commit", "committed", pr.author, "2026-12-10T10:00:00Z", "committed a1b2c3d · ${pr.title}"),
            PullRequestActivity("demo-review", "reviewed", "alex", "2026-12-11T12:00:00Z", "requested changes", "Please validate null input before normalizing the email."),
            PullRequestActivity("demo-discussion", "commented", "sam", "2026-12-12T08:00:00Z", "commented", "The stack looks good. Please add the null-input regression test before merging.")
        ))
    fun contents(file: ChangedFile): Pair<String, String> = when (file.path) {
        "src/AuthService.cs" -> before to after
        "tests/AuthServiceTests.cs" -> "" to "// Registration regression coverage\n// Reject null requests before normalization.\n// Add additional cases here.\n"
        else -> "" to "# Authentication\nRegistration normalizes the email address.\n"
    }
}
