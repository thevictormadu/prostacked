package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.*
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.prostacked.core.*
import dev.prostacked.settings.ProStackedToolSettings
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.FileDialog
import java.nio.file.Path
import javax.swing.*

internal enum class AiAction(val label: String, val start: String, val description: String, val placeholder: String) {
    REVIEW("Review with AI", "Start review", "Review the published changes and generate private draft findings.",
        "Add review instructions, requirements or a ticket link…"),
    ANALYZE("Analyze with AI", "Start analysis", "Assess published feedback without editing files or posting replies.",
        "What should the analysis focus on?"),
    FIX("Fix with AI", "Start fix", "Open an AI terminal to make local edits for this feedback.",
        "Add instructions or constraints for this fix…")
}

internal data class AiActionOptions(
    val provider: AiProvider, val model: String, val instructions: String = "",
    val attachments: List<String> = emptyList(), val strictScope: Boolean = false,
    /** Read the PR's other stack layers before deciding on a fix. */
    val checkStack: Boolean = false,
    val stackInstructions: String = "", val repositoryInstructions: String = "",
    val excludedInstructionFiles: Set<String> = emptySet(),
    /** The branch whose instruction files apply: the PR's base, or the base of its whole stack. */
    val trunk: String? = null,
)

/** What earlier runs left behind. [layers] is the number of PRs that share [stackInstructions]. */
internal data class AiActionContext(
    val instructions: String = "", val files: List<String> = emptyList(), val strictScope: Boolean = false,
    val stackInstructions: String = "", val layers: Int = 0,
    val repositoryInstructions: String = "", val excludedInstructionFiles: Set<String> = emptySet(),
    val noInstructionFiles: String = "", val instructionFiles: () -> List<String> = { emptyList() },
)

internal class AiActionDialog(
    private val project: Project, private val root: Path, private val runner: ProcessRunner, private val demo: Boolean, pr: Int,
    private val action: AiAction, private val threads: List<ReviewThread>, initialProvider: AiProvider,
    saved: AiActionContext, otherLayers: Int = 0,
) : DialogWrapper(project) {
    private val tools = ProStackedToolSettings.get().state
    private var provider = initialProvider
        private set
    private val models = AiProvider.entries.associateWith {
        ReviewModelPicker(it, runner, discoverEnabled = !demo).apply { text = tools.options(it).model }
    }
    fun selection() = AiActionOptions(provider, models.getValue(provider).text, instructions,
        files.toList(), action == AiAction.REVIEW && strictScope, checkStack.isVisible && checkStack.isSelected,
        tabs.text(InstructionScope.STACK), tabs.text(InstructionScope.REPOSITORY), guidance.excluded())
    private val checkStack = JBCheckBox("Also check other layers in this stack", true).apply {
        isVisible = this@AiActionDialog.action != AiAction.REVIEW && otherLayers > 0
        toolTipText = "Read ${if (otherLayers == 1) "the other layer" else "the $otherLayers other layers"} to see whether the change was already made there. Takes a little longer."
    }
    private val files = saved.files.toMutableList()
    private val tabs = ReviewInstructionTabs(
        listOfNotNull(InstructionScope.RUN to if (action == AiAction.REVIEW) "This PR" else "This run",
            (InstructionScope.STACK to "This stack").takeIf { action == AiAction.REVIEW && saved.layers > 1 },
            InstructionScope.REPOSITORY to "Every PR in this repo").toMap(),
        mapOf(InstructionScope.RUN to saved.instructions, InstructionScope.STACK to saved.stackInstructions, InstructionScope.REPOSITORY to saved.repositoryInstructions),
        mapOf(InstructionScope.RUN to action.placeholder, InstructionScope.STACK to "Shared by all ${saved.layers} PRs in this stack, such as the ticket…",
            InstructionScope.REPOSITORY to "Conventions the AI should always follow in this repository…")) { updateContext() }
    private val context get() = tabs.area
    private val instructions get() = tabs.text(InstructionScope.RUN)
    /** Repository conventions aren't a scope, so they don't count for strict mode. */
    private val scopeText get() = instructions + tabs.text(InstructionScope.STACK)
    private val guidance = InstructionFilesSummary(saved.excludedInstructionFiles, saved.noInstructionFiles)
    private val strict = StrictScopeOption(saved.strictScope)
    private val strictScope get() = strict.isEnabled && strict.isSelected
    private val chips = AttachmentChips()
    private val attachments = object : JBScrollPane(chips) {
        override fun getPreferredSize(): Dimension {
            val height = chips.preferredSize.height.coerceAtMost(JBUI.scale(100))
            return Dimension(JBUI.scale(540), height + insets.top + insets.bottom)
        }
    }.apply {
        border = JBUI.Borders.empty(4, 8)
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }
    private val options = JPanel(VerticalLayout(JBUI.scale(8))).apply { isVisible = false }
    private val toggle = button("") { expand(!options.isVisible) }
    private val plus = button("") { showAttachments() }.apply {
        icon = AllIcons.General.Add
        toolTipText = "Attach context"
        accessibleContext.accessibleName = toolTipText
        isBorderPainted = false
        isContentAreaFilled = false
        preferredSize = JBUI.size(28, 26)
    }
    private val providerButton = DropDownButton { showProviders() }
    private val controls = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
        add(providerButton, BorderLayout.WEST)
        if (action == AiAction.REVIEW) add(strict, BorderLayout.EAST)
    }
    private val missing = JBLabel().apply { icon = AllIcons.General.Warning }
    private val setupActions = JPanel(FilterWrapLayout())
    private val warning = JPanel(VerticalLayout(JBUI.scale(6))).apply {
        add(missing)
        add(setupActions)
    }
    private fun installed(value: AiProvider) = demo || runner.providerInstalled(value)
    private fun checkAgain() {
        updateAvailability()
        models.getValue(provider).refreshModels()
    }
    private fun openSettings() {
        com.intellij.openapi.options.ShowSettingsUtil.getInstance().showSettingsDialog(project,
            dev.prostacked.settings.AiProviderConfigurable::class.java)
        checkAgain()
    }
    private fun updateAvailability() {
        val available = AiProvider.entries.filter(::installed)
        val ready = provider in available
        warning.isVisible = !ready
        branding.isVisible = ready && !options.isVisible
        setupActions.removeAll()
        if (!ready) {
            missing.text = if (available.isEmpty()) "Install an AI CLI and sign in, then check again."
                else "${providerName(provider)} CLI unavailable. Choose a provider or install it."
            available.forEach { value ->
                setupActions.add(ActionLink("Use ${providerName(value)}").apply {
                    addActionListener { selectProvider(value); updateAvailability() }
                })
            }
            (AiProvider.entries - available.toSet()).forEach { value ->
                setupActions.add(ActionLink("Install ${providerName(value)}").apply {
                    addActionListener { com.intellij.ide.BrowserUtil.browse(value.installUrl) }
                })
            }
            setupActions.add(ActionLink("Open AI settings").apply { addActionListener { openSettings() } })
            setupActions.add(ActionLink("Check again").apply { addActionListener { checkAgain() } })
        }
        models.getValue(provider).isEnabled = ready
        isOKActionEnabled = ready && plus.isEnabled
        window?.pack()
    }
    private val branding = AiProviderBranding.label(provider)
    init {
        title = "${action.label} · PR #$pr"
        setOKButtonText(action.start)
        selectProvider(provider)
        updateFiles()
        init()
        updateAvailability()
        object : SwingWorker<List<String>, Unit>() {
            override fun doInBackground() = saved.instructionFiles()
            override fun done() {
                if (isDisposed) return
                guidance.show(runCatching { get() }.getOrDefault(emptyList()))
                if (options.isVisible) window?.pack()
            }
        }.execute()
    }
    private fun expand(show: Boolean) {
        options.isVisible = show
        branding.isVisible = !show && !warning.isVisible
        updateContext()
        window?.pack()
        if (show) context.requestFocusInWindow()
    }
    private fun updateContext() {
        strict.updateContext(scopeText, files.firstOrNull())
        guidance.ownInstructions(tabs.text(InstructionScope.REPOSITORY).isNotEmpty())
        toggle.icon = if (options.isVisible) AllIcons.General.ArrowDown else AllIcons.General.ArrowRight
        toggle.text = when {
            options.isVisible -> "Hide options"
            scopeText.isEmpty() && files.isEmpty() -> "Context and options (optional)"
            else -> "Options · context included" + if (strictScope) " · strict mode" else ""
        }
    }
    private fun providerName(value: AiProvider) = if (value == AiProvider.COPILOT) "GitHub Copilot" else value.label
    private fun selectProvider(value: AiProvider) {
        controls.remove(models.getValue(provider))
        provider = value
        providerButton.icon = AiProviderBranding.icon(value)
        providerButton.text = providerName(value)
        branding.icon = providerButton.icon
        branding.text = "Powered by " + providerName(value)
        controls.add(models.getValue(value), BorderLayout.CENTER)
        controls.revalidate()
        controls.repaint()
    }
    private fun showProviders() {
        JPopupMenu().apply {
            AiProvider.entries.forEach { value ->
                val available = installed(value)
                val label = providerName(value) + if (available) "" else " · CLI unavailable"
                add(AiMenuItem(label, AiProviderBranding.icon(value), provider == value).apply {
                    isEnabled = available
                    addActionListener { selectProvider(value); updateAvailability() }
                })
            }
            val unavailable = AiProvider.entries.filterNot(::installed)
            if (unavailable.isNotEmpty()) {
                addSeparator()
                unavailable.forEach { value ->
                    add(AiMenuItem("Install ${providerName(value)} CLI", AiProviderBranding.icon(value)).apply {
                        addActionListener { com.intellij.ide.BrowserUtil.browse(value.installUrl) }
                    })
                }
                add(AiMenuItem("Open AI settings").apply { addActionListener { openSettings() } })
            }
        }.show(providerButton, 0, providerButton.height)
    }
    private fun showAttachments() {
        ProjectContextPicker(root, ::chooseLocalFiles) { attach(listOf(it), root) }.showAt(plus)
    }

    private fun chooseLocalFiles() {
        // Wait for the flyout to release focus before opening the native dialog.
        ApplicationManager.getApplication().invokeLater(Runnable {
            if (isDisposed || !plus.isShowing) return@Runnable
            if (SystemInfo.isMac) {
                chooseMacFiles()
                return@Runnable
            }
            val owner = SwingUtilities.getWindowAncestor(plus)
            val title = "Upload from Local Machine"
            val chooser = when (owner) {
                is java.awt.Dialog -> FileDialog(owner, title, FileDialog.LOAD)
                is java.awt.Frame -> FileDialog(owner, title, FileDialog.LOAD)
                else -> return@Runnable
            }
            val paths = try {
                chooser.isMultipleMode = true
                chooser.isVisible = true
                chooser.files.map { it.toPath() }
            } finally {
                chooser.dispose()
            }
            if (!isDisposed && paths.isNotEmpty()) attach(paths, null)
        }, ModalityState.stateForComponent(plus))
    }

    private var localPicker: Process? = null

    private fun chooseMacFiles() {
        if (!plus.isEnabled) return
        setErrorText(null)
        val picker = try {
            ProcessBuilder("/usr/bin/osascript", "-l", "JavaScript", "-e", macContextPanel)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: java.io.IOException) {
            setErrorText("Could not open the macOS file picker. ${e.message}")
            return
        }
        localPicker = picker
        plus.isEnabled = false
        isOKActionEnabled = false
        object : SwingWorker<List<Path>, Unit>() {
            override fun doInBackground(): List<Path> {
                val output = picker.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                check(picker.waitFor() == 0) { "Could not open the macOS file picker." }
                return macContextPaths(output)
            }

            override fun done() {
                localPicker = null
                if (isDisposed) return
                plus.isEnabled = true
                window?.toFront()
                val paths = runCatching { get() }.getOrElse {
                    setErrorText(it.cause?.message ?: it.message)
                    emptyList()
                }
                if (paths.isEmpty()) updateAvailability() else attach(paths, null)
            }
        }.execute()
    }

    override fun dispose() {
        localPicker?.destroy()
        super.dispose()
    }

    private fun attach(paths: List<Path>, projectRoot: Path?) {
        setErrorText(null)
        val existing = files.toList()
        plus.isEnabled = false
        isOKActionEnabled = false
        object : SwingWorker<List<String>, Unit>() {
            override fun doInBackground() = reviewContextFiles(paths, projectRoot, existing)
            override fun done() {
                if (isDisposed) return
                plus.isEnabled = true
                updateAvailability()
                runCatching { get() }.onSuccess {
                    files.addAll(it - existing.toSet())
                    updateFiles()
                    context.requestFocusInWindow()
                }.onFailure { setErrorText(it.cause?.message ?: it.message) }
            }
        }.execute()
    }
    private fun updateFiles() {
        chips.removeAll()
        files.forEach { file ->
            val path = Path.of(file)
            val remove = button("") {
                files.remove(file)
                updateFiles()
                context.requestFocusInWindow()
            }.apply {
                icon = AllIcons.Actions.Close
                isContentAreaFilled = false
                isBorderPainted = false
                preferredSize = JBUI.size(24, 24)
                toolTipText = "Remove $file"
                accessibleContext.accessibleName = toolTipText
            }
            val chip = JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
                background = UIUtil.getPanelBackground()
                border = JBUI.Borders.empty(2, 6, 2, 2)
                add(JBLabel(path.fileName.toString(), AllIcons.Actions.Attach, JBLabel.LEADING).apply {
                    toolTipText = file
                })
                add(remove, BorderLayout.EAST)
                preferredSize = Dimension(preferredSize.width.coerceAtMost(JBUI.scale(515)), JBUI.scale(28))
            }
            chips.add(chip)
        }
        attachments.isVisible = files.isNotEmpty()
        updateContext()
        chips.revalidate()
        chips.repaint()
        if (options.isVisible) window?.pack()
    }
    override fun createCenterPanel(): JComponent = object : JPanel(VerticalLayout(JBUI.scale(10))) {
        override fun getPreferredSize(): Dimension = super.getPreferredSize().apply { width = JBUI.scale(580) }
    }.apply {
        add(branding)
        add(JBLabel(action.description))
        if (threads.isNotEmpty()) add(aiFeedbackPreview(threads))
        add(checkStack)
        add(guidance.label)
        add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { add(toggle) })
        val composer = JPanel(BorderLayout()).apply {
            border = JBUI.Borders.customLine(JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground())
            background = context.background
            add(attachments, BorderLayout.NORTH)
            add(tabs)
            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(2))).apply { isOpaque = false; add(plus) }, BorderLayout.SOUTH)
        }
        options.add(composer)
        options.add(object : JBScrollPane(guidance.choices) {
            override fun getPreferredSize() = Dimension(JBUI.scale(540), guidance.choices.preferredSize.height.coerceAtMost(JBUI.scale(130)))
        }.apply {
            border = JBUI.Borders.empty()
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        })
        options.add(controls)
        if (action == AiAction.REVIEW) options.add(dialogParagraph("Strict mode flags changes outside your instructions or attached requirements. Supporting changes are allowed.").apply {
            font = JBUI.Fonts.smallFont()
            foreground = UIUtil.getContextHelpForeground()
        })
        add(options)
        add(warning)
    }
    override fun doOKAction() {
        if (!plus.isEnabled || !installed(provider)) {
            updateAvailability()
            return
        }
        super.doOKAction()
    }
    override fun doValidate(): ValidationInfo? {
        if (tabs.totalLength > 20_000) {
            if (!options.isVisible) expand(true)
            return ValidationInfo("Keep all instructions together under 20,000 characters.", context)
        }
        return null
    }
}

internal fun aiFeedbackPreview(threads: List<ReviewThread>): JBScrollPane {
    val page = ReviewPage().apply {
        border = JBUI.Borders.empty(10, 12, 6, 16)
        threads.forEachIndexed { index, thread ->
            val comment = thread.comments.first()
            val location = thread.path + (thread.line?.let { ":$it" } ?: "")
            if (index > 0) add(JSeparator())
            add(JPanel(BorderLayout(JBUI.scale(10), 0)).apply {
                isOpaque = false
                add(JBLabel(location).apply {
                    putClientProperty("html.disable", true)
                    font = JBFont.label().asBold()
                    toolTipText = location
                }, BorderLayout.CENTER)
                add(JBLabel("@${comment.author}").apply {
                    icon = githubAvatar(comment.author, comment.avatarUrl)
                    foreground = UIUtil.getContextHelpForeground()
                    font = JBUI.Fonts.smallFont()
                }, BorderLayout.EAST)
            })
            add(aiMarkdownView(editablePublishedBody(comment.body)))
        }
    }
    return JBScrollPane(page).apply {
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        preferredSize = JBUI.size(560, if (threads.size == 1) 136 else 200)
    }
}

internal class StrictScopeOption(initiallySelected: Boolean = false) : com.intellij.ui.components.JBCheckBox("Strict mode", initiallySelected) {
    fun updateContext(text: String, file: String?) {
        isEnabled = text.isNotBlank() || !file.isNullOrBlank()
        if (!isEnabled) isSelected = false
        toolTipText = if (isEnabled) "Check PR changes against the supplied scope" else "Add instructions or attach a file to enable strict scope review"
    }
}

/** Size the composer by wrapped rows and allow vertical scrolling after three rows. */
internal class AttachmentChips : JPanel(FilterWrapLayout(JBUI.scale(560))), Scrollable {
    init { isOpaque = false }
    override fun getPreferredScrollableViewportSize() = preferredSize
    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = false
    override fun getScrollableUnitIncrement(rect: java.awt.Rectangle, orientation: Int, direction: Int) = JBUI.scale(32)
    override fun getScrollableBlockIncrement(rect: java.awt.Rectangle, orientation: Int, direction: Int) = rect.height
}

/** Keeps the provider icon while showing the platform drop-down arrow after the text. */
private class DropDownButton(action: () -> Unit) : JButton() {
    private val arrow = AllIcons.General.ArrowDown
    init { horizontalAlignment = SwingConstants.LEADING; addActionListener { action() } }
    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply { width += arrow.iconWidth + JBUI.scale(4) }
    override fun paintComponent(g: java.awt.Graphics) {
        super.paintComponent(g)
        arrow.paintIcon(this, g, width - insets.right - arrow.iconWidth, (height - arrow.iconHeight) / 2)
    }
}
