package dev.prostacked.core

data class ReviewerOption(val login: String, val name: String, val team: Boolean = false, val requested: Boolean = false,
                          val avatarUrl: String? = null) {
    fun label(owner: String) = if (team) "$owner/$login · Team" else "@$login"
}
data class ReviewerDirectory(val reviewers: List<ReviewerOption>, val warnings: List<String> = emptyList())

/** Repository-scoped candidates; a team slug and user login are separate identities. */
fun GitHubGateway.reviewers(repo: Repository, pr: PullRequest): ReviewerDirectory {
    val warnings = mutableListOf<String>()
    val requested = runCatching { api("repos/${repo.slug}/pulls/${pr.number}/requested_reviewers").obj() }
        .onFailure { warnings.add("Could not check existing review requests.") }.getOrNull()
    val users = runCatching { pages("repos/${repo.slug}/collaborators") }
        .onFailure { warnings.add("Could not load users. Check repository access and retry.") }.getOrDefault(emptyList())
    val teams = runCatching {
        if (api("repos/${repo.slug}").obj().child("owner").str("type") == "Organization") pages("repos/${repo.slug}/teams")
        else emptyList()
    }.onFailure { warnings.add("Could not load teams. Check organization access and retry.") }.getOrDefault(emptyList())
    val requestedUsers = requested?.items("users").orEmpty().map { it.str("login").lowercase() }.toSet()
    val requestedTeams = requested?.items("teams").orEmpty().map { it.str("slug").lowercase() }.toSet()
    val options = users.filter { it.str("login").isNotBlank() && !it.str("login").equals(pr.author, true) && it.str("type") != "Bot" }
        .map { ReviewerOption(it.str("login"), it.str("name"), requested = it.str("login").lowercase() in requestedUsers,
            avatarUrl = it.str("avatar_url").ifBlank { null }) } +
        teams.filter { it.str("slug").isNotBlank() }.map {
            ReviewerOption(it.str("slug"), it.str("name"), team = true, requested = it.str("slug").lowercase() in requestedTeams)
        }
    return ReviewerDirectory(options.distinctBy { it.team to it.login.lowercase() }.sortedBy { it.login.lowercase() }, warnings)
}
