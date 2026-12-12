package dev.prostacked.ui

import dev.prostacked.core.AiProvider

internal data class AiFailureFeedback(val title: String, val detail: String, val install: Boolean)
internal fun aiFailureFeedback(provider: AiProvider, detail: String): AiFailureFeedback {
    val missing = detail.contains("${provider.executable} was not found", true)
    val badPath = detail.contains("Configured ${provider.executable} path", true)
    return AiFailureFeedback(when {
        missing -> "${provider.label} CLI is not installed or could not be found"
        badPath -> "Check the ${provider.label} CLI executable path"
        else -> "${provider.label} AI request failed"
    }, when {
        missing -> "Install ${provider.label} CLI, run ${provider.executable} login, then select its executable in ProStacked settings.\n\n$detail"
        badPath -> "Choose a valid executable in Settings > Tools > ProStacked.\n\n$detail"
        else -> detail
    }, missing)
}
