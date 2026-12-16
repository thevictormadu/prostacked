package dev.prostacked.core

import com.google.gson.JsonObject

internal fun JsonObject.rollup() =
    child("commits").items("nodes").firstOrNull()?.child("commit")?.child("statusCheckRollup") ?: JsonObject()

internal fun String.hasCheckIssues() = this in setOf("FAILURE", "ERROR", "PENDING", "EXPECTED")

internal fun String.optionalCheckMessage() = when (this) {
    "FAILURE", "ERROR" -> "Optional checks failing"
    else -> "Optional checks pending"
}

// Only fetch individual contexts when the aggregate would otherwise prevent a merge.
// isRequired is PR-specific, even when several PRs share the same head commit.
internal fun GitHubGateway.optionalCheckIssues(repo: Repository, summaries: Map<Int, JsonObject>): Set<Int> {
    val candidates = summaries.filter { (number, pr) ->
        number > 0 && pr.str("headRefOid").isNotBlank() &&
            pr.githubMergeState() in setOf("CLEAN", "UNSTABLE") && pr.rollup().str("state").hasCheckIssues()
    }
    val verified = mutableSetOf<Int>()
    for (batch in candidates.keys.chunked(20)) {
        val observedIssues = mutableSetOf<Int>()
        val cursors = batch.associateWith { "" }.toMutableMap()
        while (cursors.isNotEmpty()) {
            val fields = cursors.entries.joinToString(" ") { (number, cursor) ->
                val after = if (cursor.isEmpty()) "" else ",after:${json.toJson(cursor)}"
                """pr$number:pullRequest(number:$number){
                    headRefOid mergeable mergeStateStatus reviewDecision commits(last:1){nodes{commit{statusCheckRollup{
                        state contexts(first:100$after){
                            pageInfo{hasNextPage endCursor}
                            nodes{
                                ... on CheckRun{isRequired(pullRequestNumber:$number) status conclusion}
                                ... on StatusContext{isRequired(pullRequestNumber:$number) state}
                            }
                        }
                    }}}}
                }"""
            }
            val response = runCatching {
                graphql("query(\$owner:String!,\$name:String!){repository(owner:\$owner,name:\$name){$fields}}",
                    objectOf("owner" to repo.owner, "name" to repo.name)).child("repository")
            }.getOrNull() ?: break
            for ((number, cursor) in cursors.toMap()) {
                cursors.remove(number)
                val original = candidates.getValue(number)
                val current = response.child("pr$number")
                if (current.githubMergeState() != original.githubMergeState() ||
                    listOf("headRefOid", "reviewDecision").any { original.str(it) != current.str(it) } ||
                    current.rollup().str("state") != original.rollup().str("state")) continue
                val contexts = current.rollup().child("contexts")
                val nodes = contexts.items("nodes")
                if (nodes.isEmpty() || nodes.size != contexts.getAsJsonArray("nodes").size()) continue
                if (nodes.any { it.str("isRequired") !in setOf("true", "false") || (it.bool("isRequired") && !it.passed()) }) continue
                if (nodes.any { !it.passed() }) observedIssues.add(number)
                val page = contexts.child("pageInfo")
                when (page.str("hasNextPage")) {
                    "false" -> if (number in observedIssues) verified.add(number)
                    "true" -> page.str("endCursor").takeIf { it.isNotBlank() && it != cursor }?.let { cursors[number] = it }
                }
            }
        }
    }
    return verified
}

private fun JsonObject.passed() = str("state") == "SUCCESS" ||
    (str("status") == "COMPLETED" && str("conclusion") in setOf("SUCCESS", "NEUTRAL", "SKIPPED"))
