package dev.prostacked.core

// Strip terminal instructions, including OSC hyperlinks, while retaining their visible text.
private val terminalStrings = Regex("(?:\\u001B[\\]PX^_]|[\\u0090\\u0098\\u009D-\\u009F])[^\\u0007\\u001B\\u009C]*(?:\\u0007|\\u001B\\\\|\\u009C|$)")
private val terminalControls = Regex("(?:\\u001B\\[|\\u009B)[0-?]*[ -/]*[@-~]|\\u001B[ -/]*[@-Z\\\\-_]")

internal fun plainJobLog(value: String): String = terminalControls.replace(terminalStrings.replace(value, ""), "")
    .filter { it == '\n' || it == '\r' || it == '\t' || !it.isISOControl() }
