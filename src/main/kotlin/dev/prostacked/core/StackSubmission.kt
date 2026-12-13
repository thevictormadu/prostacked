package dev.prostacked.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.file.Path
import java.time.Duration

fun stackSubmitCommand(remote: String) = listOf("gh", "stack", "submit", "--auto", "--remote", remote)
fun stackReadyCommand(repository: String, number: Int, ready: Boolean) =
    listOf("gh", "pr", "ready", number.toString(), "--repo", repository) + if (ready) emptyList() else listOf("--undo")
/** Display only; commands are executed as argument arrays, never through a shell. */
fun displayStackCommand(arguments: List<String>): String = "$ " + arguments.joinToString(" ") {
    if (it.matches(Regex("[A-Za-z0-9_./:@=-]+"))) it else "'" + it.replace("'", "'\\''") + "'"
}
fun canSetStackReadiness(layer: StackLayer) = layer.state.lowercase() in setOf("open", "draft", "local")
data class StackSubmissionResult(val output: String, val warnings: List<String>)

/** The CLI owns branch publication, PR creation, base updates, and native stack grouping. */
class StackSubmission(private val repo: Repository, private val delegate: ProcessRunner) {
    fun submit(stack: PrStack, readiness: Map<String, Boolean>, token: Cancellation,
               progress: (String) -> Unit = {}, expectedCheckout: String? = null): StackSubmissionResult {
        val runner = object : ProcessRunner() {
            override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation,
                             timeout: Duration, onLine: (String) -> Unit) = delegate.run(root, arguments, input, token, timeout, onLine)
        }
        val git = GitWorkspace(repo.root, runner)
        fun current(): JsonObject = JsonParser.parseString(runner.run(repo.root, listOf("gh", "stack", "view", "--json"))
            .checked("Read local stack")).asJsonObject
        fun validate(actual: JsonObject) {
            require(actual.str("trunk") == stack.base && actual.items("branches").map { it.str("name") } == stack.layers.map { it.branch }) {
                "The local stack changed. Refresh and reopen Push Stack."
            }
            stack.layers.forEach { layer ->
                val linked = actual.items("branches").first { it.str("name") == layer.branch }.child("pr").int("number")
                require(layer.pr == null || linked == layer.pr) { "The PR linked to ${layer.branch} changed. Refresh before pushing." }
            }
        }
        return git.exclusive {
            require(readiness.keys == stack.layers.filter(::canSetStackReadiness).map { it.branch }.toSet()) {
                "Review the readiness of every active layer before pushing."
            }
            if (expectedCheckout != null) require(git.branch() == expectedCheckout) { "Checkout changed. Reopen Push Stack to review the targets." }
            git.ensureClean()
            require(git.branch() in stack.layers.map { it.branch }) { "Check out a layer of this stack first." }
            val before = current(); validate(before)
            require(before.items("branches").none { it.bool("isQueued") && it.str("name") in readiness }) {
                "A pull request is queued for merge. Remove it from the merge queue before changing its review state."
            }
            token.check()
            val submit = stackSubmitCommand(repo.remote)
            progress(displayStackCommand(submit))
            val output = runner.run(repo.root, submit, timeout = Duration.ofMinutes(15), onLine = progress).checkedStackOutput("Push stack")
            val after = try {
                token.check()
                current().also(::validate)
            } catch (error: Exception) {
                return@exclusive StackSubmissionResult(output, listOf("Branches were submitted. Refresh before updating PR readiness. ${error.message}"))
            }
            val warnings = mutableListOf<String>()
            val api = GitHubGateway(repo.root, runner)
            val completed = mutableListOf<String>()
            for (layer in stack.layers.filter { it.branch in readiness }) {
                if (runCatching { token.check() }.isFailure) {
                    warnings.add("Stopped before ${layer.branch}. Inspect remaining PR states before retrying.")
                    break
                }
                val number = after.items("branches").first { it.str("name") == layer.branch }.child("pr").int("number")
                if (number <= 0) warnings.add("${layer.branch}: no PR was returned by the CLI; readiness was not changed.")
                else try {
                    val pr = api.api("repos/${repo.slug}/pulls/$number").obj()
                    check(pr.child("head").str("ref") == layer.branch &&
                        pr.child("head").child("repo").str("full_name").equals(repo.slug, true)) {
                        "GitHub returned a different source branch; readiness was not changed."
                    }
                    if (pr.str("state") != "open") {
                        warnings.add("PR #$number is ${pr.str("state")}; readiness was not changed.")
                    } else {
                        check(pr.has("draft") && !pr.get("draft").isJsonNull) { "GitHub did not return the draft state." }
                        val ready = readiness.getValue(layer.branch)
                        if (pr.bool("draft") == ready) {
                            val command = stackReadyCommand(repo.slug, number, ready)
                            progress(displayStackCommand(command))
                            runner.run(repo.root, command, onLine = progress).checked("Update PR #$number review state")
                            completed.add("${layer.branch} · PR #$number marked ${if (ready) "ready" else "draft"}")
                        }
                    }
                } catch (error: Exception) {
                    warnings.add("${layer.branch} · PR #$number: ${error.message}. Refresh to verify its state.")
                }
            }
            StackSubmissionResult((listOf(output) + completed).joinToString("\n"), warnings)
        }
    }
}
