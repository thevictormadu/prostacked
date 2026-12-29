package dev.prostacked.core

import java.net.URI

internal data class PullRequestLink(val owner: String, val repository: String, val number: Int) {
    val slug get() = "$owner/$repository"
    val cloneUrl get() = "https://github.com/$slug.git"

    companion object {
        fun parse(text: String): PullRequestLink? {
            val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", true) || !uri.host.equals("github.com", true) ||
                uri.userInfo != null || uri.port != -1) return null
            val match = Regex("^/([A-Za-z0-9_-]+)/([A-Za-z0-9_.-]+)/pull/([1-9][0-9]*)(?:/.*)?$")
                .matchEntire(uri.rawPath ?: "") ?: return null
            val (owner, repo, number) = match.destructured
            if (repo == "." || repo == "..") return null
            return PullRequestLink(owner, repo, number.toIntOrNull() ?: return null)
        }

        fun remoteSlug(url: String): String? {
            val normalized = url.trim().removeSuffix("/").removeSuffix(".git")
            val match = Regex("^(?:https://github\\.com/|git@github\\.com:|ssh://git@github\\.com/)([A-Za-z0-9_-]+)/([A-Za-z0-9_.-]+)$",
                RegexOption.IGNORE_CASE).matchEntire(normalized) ?: return null
            return "${match.groupValues[1]}/${match.groupValues[2]}"
        }
    }
}
