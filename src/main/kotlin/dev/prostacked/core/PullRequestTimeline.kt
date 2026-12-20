package dev.prostacked.core

import com.google.gson.JsonObject

/** Timeline objects have different schemas for commits, comments, reviews, and issue events. */
object PullRequestTimeline {
    /** [commitUsers] maps commit SHAs to their linked GitHub users, which timeline commit events lack. */
    fun parse(events: List<JsonObject>, commitUsers: Map<String, JsonObject> = emptyMap()): List<PullRequestActivity> = events.mapIndexed { index, event ->
        val kind = event.str("event")
        val sha = event.str("sha").ifBlank { event.str("commit_id") }
        val user = if (kind == "committed") commitUsers[sha] ?: JsonObject()
            else event.child("actor").takeIf { it.str("login").isNotBlank() } ?: event.child("user")
        val actor = (if (kind == "committed") "" else user.str("login"))
            .ifBlank { event.child("author").str("name") }.ifBlank { "GitHub" }
        val date = event.str("created_at").ifBlank { event.str("submitted_at") }
            .ifBlank { event.child("author").str("date") }.ifBlank { event.child("committer").str("date") }
        val title = when (kind) {
            "committed" -> "committed ${sha.take(7)} · ${event.str("message").lineSequence().firstOrNull().orEmpty()}"
            "commented" -> "commented"
            "reviewed" -> when (event.str("state").lowercase()) {
                "approved" -> "approved these changes"
                "changes_requested" -> "requested changes"
                else -> "reviewed these changes"
            }
            "review_requested" -> "requested review from ${event.child("requested_reviewer").str("login").ifBlank { event.child("requested_team").str("name") }}"
            "review_request_removed" -> "removed a review request"
            "merged" -> "merged this pull request${sha.takeIf(String::isNotBlank)?.let { " · ${it.take(7)}" }.orEmpty()}"
            "closed" -> "closed this pull request"
            "reopened" -> "reopened this pull request"
            "ready_for_review" -> "marked this pull request ready for review"
            "convert_to_draft" -> "converted this pull request to draft"
            "head_ref_force_pushed" -> "force-pushed the head branch"
            "head_ref_deleted" -> "deleted the head branch"
            "head_ref_restored" -> "restored the head branch"
            "base_ref_changed" -> "changed the base branch"
            "renamed" -> "renamed the pull request to ${event.child("rename").str("to")}"
            "labeled", "unlabeled" -> "${if (kind == "labeled") "added" else "removed"} label ${event.child("label").str("name")}"
            "assigned", "unassigned" -> "${kind.replaceFirstChar { it.lowercase() }} ${event.child("assignee").str("login")}"
            else -> kind.replace('_', ' ').replace('-', ' ')
        }
        PullRequestActivity(event.str("id").ifBlank { "$kind:$sha:$index" }, kind, actor, date, title,
            if (kind in setOf("commented", "reviewed")) event.str("body") else "", event.str("html_url"),
            avatarUrl = user.str("avatar_url").takeIf(String::isNotBlank),
            reviewState = event.str("state").takeIf { kind == "reviewed" }?.lowercase())
    }.sortedWith(compareBy<PullRequestActivity> { it.createdAt.isBlank() }.thenBy { it.createdAt })
}
