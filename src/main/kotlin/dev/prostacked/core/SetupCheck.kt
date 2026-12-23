package dev.prostacked.core

import java.nio.file.Path
import java.time.Duration

enum class SetupIssue(val title: String, val detail: String) {
    GH_MISSING("GitHub CLI is not installed", "ProStacked uses the GitHub CLI (gh) to read and update pull requests."),
    SIGNED_OUT("Sign in to GitHub CLI", "Run gh auth login once; ProStacked uses that account."),
    NOT_GITHUB("No GitHub.com repository found", "Add a GitHub.com remote to this Git repository, or open one that has it."),
}

/** Explains why the first connection failed, checking the cheapest prerequisite first. Null means a transient error. */
fun diagnoseSetup(root: Path, runner: ProcessRunner): SetupIssue? {
    if (runCatching { runner.executable("gh") }.isFailure) return SetupIssue.GH_MISSING
    fun ok(vararg args: String) = runCatching { runner.run(root, args.toList(), timeout = Duration.ofSeconds(20)) }.getOrNull()
    val auth = ok("gh", "auth", "status", "--hostname", "github.com") ?: return null
    if (auth.code != 0) return if ("not logged" in (auth.stderr + auth.stdout).lowercase() || "gh auth login" in auth.stderr + auth.stdout) SetupIssue.SIGNED_OUT else null
    val repo = ok("gh", "repo", "view", "--json", "url", "--jq", ".url") ?: return null
    if (repo.code != 0 || !repo.stdout.trim().startsWith("https://github.com/")) return SetupIssue.NOT_GITHUB
    return null
}
