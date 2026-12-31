package dev.prostacked.core

import dev.prostacked.settings.ToolSettingsState
import java.nio.file.Files

/** Explicit opt-in live AI request against a disposable local repository. Never contacts GitHub. */
object LiveAiProviderSmoke {
    @JvmStatic fun main(args: Array<String>) {
        val provider = AiProvider.valueOf(args.firstOrNull() ?: "CODEX")
        val root = Files.createTempDirectory("prostacked-ai-smoke-")
        val runner = ProcessRunner()
        val git = GitWorkspace(root, runner)
        git.git("init", "-b", "main")
        git.git("config", "user.name", "ProStacked Test")
        git.git("config", "user.email", "test@example.invalid")
        git.git("-c", "commit.gpgsign=false", "commit", "--allow-empty", "-m", "Base")
        val base = git.head()
        Files.writeString(root.resolve("math_utils.py"), "def add(a, b):\n    return a - b\n")
        git.git("add", "math_utils.py")
        git.git("-c", "commit.gpgsign=false", "commit", "-m", "Implement addition")
        val head = git.head()
        val settings = ToolSettingsState(provider = provider, copilot = CopilotOptions(timeoutMinutes = 3, maxFindings = 3),
            codex = CopilotOptions(model = args.getOrNull(1).orEmpty(), timeoutMinutes = 3, maxFindings = 3))
        val pr = PullRequest(1, "Implement addition", "add(a, b) must return the sum of its two numbers.", "fixture", "main", "main",
            head, base, "open", false, "", "", "fixture/local")
        val file = ChangedFile("math_utils.py", null, "added", 2, 0, "@@ -0,0 +1,2 @@\n+def add(a, b):\n+    return a - b")
        val snapshot = ReviewSnapshot(pr, listOf(file), emptyList(), emptyList(), emptyList(), head)
        println("Live ${provider.label} review: temporary fixture $root")
        val engine = CopilotRunner(root, runner, root.resolve(".git/fix-receipt.json"), options = settings.options(provider), provider = provider)
        val drafts = engine.review(snapshot, "reviewer", Repository(root, "fixture", "local"), Cancellation(), progress = ::println)
        git.ensureClean(); check(git.head() == head)
        check(drafts.all { it.state == DraftState.DRAFT && it.aiGenerated && it.anchor?.path == file.path })
        println("SUCCESS: provider=${provider.label}; draft comments=${drafts.size}; working tree unchanged; no GitHub writes")
        println(engine.reviewCoverage)
    }
}
