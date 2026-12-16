package dev.prostacked.core

import com.google.gson.JsonObject

/** Comments do not revoke an approval; dismissed and pending reviews are not active decisions. */
internal fun reviewerStatuses(reviews: List<JsonObject>): List<ReviewerStatus> = reviews
    .filter { it.str("state").uppercase() in setOf("APPROVED", "CHANGES_REQUESTED", "COMMENTED", "DISMISSED") }
    .sortedWith(compareBy<JsonObject> { it.str("submitted_at") }.thenBy { it.long("id") })
    .groupBy { it.child("user").str("login") }
    .filterKeys(String::isNotBlank)
    .map { (author, history) ->
        val decision = history.lastOrNull { it.str("state").uppercase() in setOf("APPROVED", "CHANGES_REQUESTED", "DISMISSED") } ?: history.last()
        ReviewerStatus(author, decision.str("state").uppercase(), decision.child("user").str("avatar_url").takeIf(String::isNotBlank))
    }
