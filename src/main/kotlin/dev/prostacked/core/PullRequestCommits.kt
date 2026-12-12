package dev.prostacked.core

class PullRequestCommits(private val api: GitHubGateway, private val repo: Repository) {
    fun list(pr: PullRequest): List<CreationCommit> = api.pages("repos/${repo.slug}/pulls/${pr.number}/commits").map {
        val commit = it.child("commit")
        CreationCommit(it.str("sha"), commit.str("message").lineSequence().firstOrNull().orEmpty(),
            commit.child("author").str("name"), commit.child("author").str("date"))
    }
    fun changes(commit: CreationCommit): CreationDiffPreview {
        val endpoint = "repos/${repo.slug}/commits/${commit.sha}"
        val info = api.api(endpoint).obj()
        val files = api.pages(endpoint, "files").map {
            ChangedFile(it.str("filename"), it.str("previous_filename").ifBlank { null }, it.str("status"),
                it.int("additions"), it.int("deletions"), it.str("patch").ifBlank { null })
        }
        return CreationDiffPreview(info.items("parents").firstOrNull()?.str("sha"), commit.sha, files, commit)
    }
    fun content(changes: CreationDiffPreview, file: ChangedFile): Pair<String, String> {
        val before = if (file.status == "added" || changes.beforeSha == null) ""
            else api.content(repo, file.previousPath ?: file.path, changes.beforeSha)
        val after = if (file.status == "removed") "" else api.content(repo, file.path, changes.afterSha)
        return before to after
    }
}
