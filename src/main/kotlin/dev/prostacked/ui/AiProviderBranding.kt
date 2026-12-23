package dev.prostacked.ui

import com.intellij.openapi.util.IconLoader
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.AiProvider

internal object AiProviderBranding {
    private val codex = IconLoader.getIcon("/icons/codexProvider.svg", javaClass)
    private val copilot = IconLoader.getIcon("/icons/copilotProvider.svg", javaClass)
    private val claude = IconLoader.getIcon("/icons/claudeProvider.svg", javaClass)
    private val gemini = IconLoader.getIcon("/icons/geminiProvider.svg", javaClass)
    fun icon(provider: AiProvider) = when (provider) {
        AiProvider.CODEX -> codex
        AiProvider.COPILOT -> copilot
        AiProvider.CLAUDE -> claude
        AiProvider.GEMINI -> gemini
    }
    fun label(provider: AiProvider) = JBLabel("Powered by ${provider.label}", icon(provider), JBLabel.LEADING).apply {
        foreground = UIUtil.getContextHelpForeground()
        font = JBUI.Fonts.smallFont()
        iconTextGap = JBUI.scale(6)
    }
}
