package dev.prostacked.core

class StackCommandDeclined(message: String) : IllegalStateException(message)

/** Some CLI paths decline an operation with exit zero. Keep both streams and do not report a successful write. */
internal fun CommandResult.checkedStackOutput(label: String): String {
    checked(label)
    val output = listOf(stdout.trim(), stderr.trim()).filter(String::isNotBlank).joinToString("\n")
    val declined = Regex("(?im)^\\s*(?:[!✗×]\\s*)?(?:error:|fatal:|refus(?:ed|ing)\\b|push rejected\\b|(?:cannot|unable to)\\s+(?:push|rebase|sync|unstack)\\b|[^\\n]*\\b(?:was|were) refused\\b)")
    if (declined.containsMatchIn(output)) throw StackCommandDeclined("$label did not complete.\n$output")
    return output
}
