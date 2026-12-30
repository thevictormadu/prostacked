package dev.prostacked.ui

import com.intellij.openapi.progress.ProcessCanceledException
import dev.prostacked.core.PrStack
import dev.prostacked.core.StackAddResult
import dev.prostacked.core.StackCommandDeclined
import dev.prostacked.core.StackSubmissionResult
import dev.prostacked.core.StackRemovalResult
import java.util.concurrent.CancellationException

internal enum class StackFeedbackKind { INFORMATION, WARNING, ERROR }
internal data class StackOperationFeedback(val title: String, val detail: String, val kind: StackFeedbackKind,
                                          val output: String = "", val rebasePaused: Boolean = false,
                                          val repository: String = "", val stack: PrStack? = null)

internal fun stackSuccessFeedback(label: String, output: String, paused: Boolean): StackOperationFeedback {
    if (paused) return StackOperationFeedback("Stack rebase needs attention",
        "The rebase is still paused. Resolve conflicts and stage the resolutions, then Continue rebase, or Abort rebase.",
        StackFeedbackKind.WARNING, output, true)
    val title = operationCompletionTitle(label) ?: "$label finished"
    val detail = when (label) {
        "Merging stack" -> "The merge request was submitted. GitHub may merge immediately or queue it; refresh to check each layer."
        "Push stack" -> "The push command finished. Review the CLI output for updates or skipped layers."
        "Sync stack" -> "The sync command finished. Review the CLI output and refreshed layers for the result."
        "Unstack locally and on GitHub" -> "The unstack command finished. Branches and pull requests are kept; GitHub may retain merged or queued PRs in their stack."
        "Remove local stack tracking" -> "Local stack tracking was removed. Branches, commits, and the GitHub stack are kept."
        "Creating stack" -> "The local stack was created. No pull requests were published."
        "Adding stack layer" -> "The layer was added locally. Publish stack PRs when you are ready."
        "Abort rebase" -> "The rebase was aborted. Inspect the restored branch state before continuing."
        "Continue rebase" -> "The rebase continuation finished. Inspect the refreshed stack before pushing."
        else -> if (label.startsWith("Rebase")) "The rebase command finished. Inspect the refreshed stack before pushing." else "The operation finished."
    }
    return StackOperationFeedback(title, detail, StackFeedbackKind.INFORMATION, output)
}

internal fun stackFailureFeedback(label: String, error: Throwable, paused: Boolean): StackOperationFeedback {
    val cancelled = error is CancellationException || error is ProcessCanceledException
    val detail = buildString {
        append(error.message ?: "The operation could not be completed.")
        if (cancelled) append("\nCancellation does not undo completed pushes, PR updates, or branch changes. Refresh before retrying.")
        else append("\nEarlier steps may already have completed. Refresh and inspect the stack before retrying.")
        if (paused) append("\nThe rebase is paused. Resolve conflicts and stage the resolutions, then Continue rebase, or Abort rebase.")
    }
    return StackOperationFeedback(when {
        cancelled -> "$label cancelled"
        paused -> "Stack rebase needs attention"
        error is StackCommandDeclined -> "$label not completed"
        else -> "$label failed"
    }, detail, when {
        paused || error is StackCommandDeclined -> StackFeedbackKind.WARNING
        cancelled -> StackFeedbackKind.INFORMATION
        else -> StackFeedbackKind.ERROR
    }, rebasePaused = paused)
}

internal fun WorkspaceState.withoutPausedRebase(finished: PrStack?): WorkspaceState {
    val details = stackDetails ?: return this
    if (finished == null || !sameStackForFeedback(details.stack, finished) || !details.rebaseInProgress) return this
    return copy(stackDetails = details.copy(rebaseInProgress = false, pausedBranch = null))
}

internal fun hasPausedStackRebase(state: WorkspaceState): Boolean {
    val stack = state.stack ?: return false
    val details = state.stackDetails?.takeIf { sameStackForFeedback(it.stack, stack) }
    if (details != null && state.stackDetailsError == null) return details.rebaseInProgress
    return state.stackFeedback?.let { it.repository == state.repository?.slug && it.rebasePaused &&
        it.stack?.let { original -> sameStackForFeedback(original, stack) } == true } == true
}

private fun sameStackForFeedback(first: PrStack, second: PrStack) = dev.prostacked.core.sameStack(first, second)

internal fun stackToolbarRunning(action: String, label: String?): Boolean = when (action) {
    "Add layer" -> label == "Adding stack layer"
    "Push stack" -> label in setOf("Push stack", "Pushing stack", "Loading stack review states")
    "Sync stack", "Sync stack…" -> label == "Sync stack"
    "Rebase…" -> label?.startsWith("Rebase") == true
    "Unstack…" -> label in setOf("Unstack locally and on GitHub", "Remove local stack tracking", "Unstacking", "Loading unstack options")
    "More stack actions" -> label in setOf("Publishing stack PRs", "Merging stack", "Continue rebase", "Abort rebase")
    else -> false
}

internal fun stackRemovalFeedback(result: StackRemovalResult): StackOperationFeedback = when {
    result.cancelled -> StackOperationFeedback("Unstack cancelled", result.error.orEmpty(), StackFeedbackKind.WARNING, result.completed.joinToString("\n"))
    result.error != null -> StackOperationFeedback("Unstack stopped", result.error, StackFeedbackKind.ERROR, result.completed.joinToString("\n"))
    else -> StackOperationFeedback("Stack unstacked", "The selected unstack actions completed. Review the details for the actions performed.",
        StackFeedbackKind.INFORMATION, result.completed.joinToString("\n"))
}

internal fun stackAddFeedback(result: StackAddResult): StackOperationFeedback {
    val error = result.error ?: return StackOperationFeedback(
        if (result.added.size == 1) "Stack layer added" else "${result.added.size} stack layers added",
        "${if (result.added.size == 1) "The layer was" else "The layers were"} added locally. Publish stack PRs when you are ready.",
        StackFeedbackKind.INFORMATION, result.output)
    val cancelled = error is CancellationException || error is ProcessCanceledException
    val total = result.added.size + result.remaining.size
    return StackOperationFeedback("${if (cancelled) "Adding layers cancelled" else "Adding layers stopped"}: ${result.added.size} of $total added",
        buildString {
            append("Added: ${result.added.joinToString(", ")}")
            if (result.remaining.isNotEmpty()) append("\nNot added: ${result.remaining.joinToString(", ")}")
            error.message?.takeIf(String::isNotBlank)?.let { append("\n$it") }
            append("\nThe added layers stay in the stack.")
            if (result.remaining.isNotEmpty()) append(" Use Add layer again for the rest.")
        }, if (cancelled || error is StackCommandDeclined) StackFeedbackKind.WARNING else StackFeedbackKind.ERROR, result.output)
}

internal fun stackSubmissionFeedback(result: StackSubmissionResult, paused: Boolean): StackOperationFeedback {
    if (paused) return stackSuccessFeedback("Pushing stack", result.output, true)
    return if (result.warnings.isEmpty()) StackOperationFeedback("Stack pushed",
        "Stack publication finished and the selected review states were applied.", StackFeedbackKind.INFORMATION, result.output)
    else StackOperationFeedback("Stack pushed with warnings",
        "Stack publication finished, but some review states could not be applied:\n" + result.warnings.joinToString("\n"),
        StackFeedbackKind.WARNING, result.output)
}
