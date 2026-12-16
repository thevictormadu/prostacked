package dev.prostacked.core

import java.util.Base64

/** Replace only the reviewed lines. An empty fence deletes them, a blank line replaces them. */
internal fun applySuggestion(text: String, anchor: LineAnchor, original: String, literal: String): String {
    require(anchor.side == DiffSide.RIGHT && '\u0000' !in text && '\u0000' !in literal)
    val separator = if ("\r\n" in text) "\r\n" else "\n"
    val normalized = text.replace(separator, "\n")
    require('\r' !in normalized && (separator == "\n" || '\n' !in text.replace(separator, ""))) {
        "Cannot safely edit a file with mixed line endings."
    }
    val terminated = normalized.endsWith('\n')
    val lines = normalized.removeSuffix("\n").split('\n').toMutableList()
    check(anchor.endLine <= lines.size && lines.subList(anchor.startLine - 1, anchor.endLine).joinToString("\n") == original) {
        "The selected lines changed. Refresh the PR and review the suggestion again."
    }
    lines.subList(anchor.startLine - 1, anchor.endLine).clear()
    if (literal.isNotEmpty()) lines.addAll(anchor.startLine - 1, literal.removeSuffix("\n").split('\n'))
    // Deleting the last unterminated line leaves the preceding line's separator intact.
    val deletedTail = literal.isEmpty() && lines.size == anchor.startLine - 1
    val result = lines.joinToString(separator) + if ((terminated || deletedTail) && lines.isNotEmpty()) separator else ""
    check(result != text) { "This suggestion makes no changes." }
    return result
}

internal fun GitHubGateway.commitSuggestion(pr: PullRequest, anchor: LineAnchor, comment: ReviewComment,
                                            original: String, literal: String, headline: String, token: Cancellation) {
    token.check()
    check(anchor.commit == pr.headSha && headline.isNotBlank() && anchor.side == DiffSide.RIGHT)
    val data = graphql("""
        query(${'$'}pr: ID!, ${'$'}comment: ID!, ${'$'}path: String!) {
          comment: node(id: ${'$'}comment) { ... on PullRequestReviewComment { body outdated path line startLine pullRequest { id } } }
          pr: node(id: ${'$'}pr) { ... on PullRequest {
            state headRef { id name repository { nameWithOwner } target { ... on Commit {
              oid file(path: ${'$'}path) { mode object { ... on Blob { text byteSize isTruncated } } }
            } } }
          } }
        }
    """.trimIndent(), objectOf("pr" to pr.nodeId, "comment" to comment.nodeId, "path" to anchor.path))
    val branch = data.child("pr").child("headRef")
    val target = branch.child("target")
    val source = data.child("comment")
    val startLine = source.int("startLine").takeIf { it > 0 } ?: source.int("line")
    check(source.child("pullRequest").str("id") == pr.nodeId && source.str("path") == anchor.path &&
        startLine == anchor.startLine && source.int("line") == anchor.endLine &&
        data.child("pr").str("state") == "OPEN" && branch.str("id").isNotBlank() &&
        branch.str("name") == pr.head && branch.child("repository").str("nameWithOwner") == pr.headRepository &&
        target.str("oid") == anchor.commit && !source.bool("outdated") && source.str("body") == comment.body) {
        "The PR or suggestion changed. Refresh and review it again."
    }
    val file = target.child("file")
    val blob = file.child("object")
    val text = blob.str("text")
    // Git mode 100644. Avoid converting links or executable scripts to regular files.
    check(file.int("mode") == 33188 && blob.has("text") && !blob.get("text").isJsonNull &&
        !blob.bool("isTruncated") && '\uFFFD' !in text && text.toByteArray().size == blob.int("byteSize")) {
        "Only complete, non-executable UTF-8 text files can be committed here. Open this suggestion on GitHub."
    }
    val updated = applySuggestion(text, anchor, original, literal)
    val addition = objectOf("path" to anchor.path, "contents" to Base64.getEncoder().encodeToString(updated.toByteArray()))
    val input = objectOf("branch" to objectOf("id" to branch.str("id")), "expectedHeadOid" to anchor.commit,
        "message" to objectOf("headline" to headline), "fileChanges" to objectOf("additions" to listOf(addition)))
    token.check()
    val result = graphql("mutation(${'$'}input: CreateCommitOnBranchInput!) { createCommitOnBranch(input: ${'$'}input) { commit { oid } } }",
        objectOf("input" to input))
    check(result.child("createCommitOnBranch").child("commit").str("oid").isNotBlank()) {
        "GitHub did not confirm the commit. Refresh before retrying."
    }
}
