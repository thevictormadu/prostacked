package dev.prostacked.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import dev.prostacked.core.ReviewAttachment
import java.awt.BorderLayout
import java.awt.Dimension
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.JPanel

internal class AiReviewContextDialog(
    private val project: Project, pr: Int, initialInstructions: String, initialFile: String?, initialStrictScope: Boolean = false,
) : DialogWrapper(project) {
    private val context = JBTextArea(initialInstructions, 7, 48).apply {
        lineWrap = true
        wrapStyleWord = true
        border = JBUI.Borders.empty(8)
        emptyText.text = "Review instructions, requirements, wiki or spec links…"
        accessibleContext.accessibleName = "Additional review context"
    }
    private val contextScroll = JBScrollPane(context).apply { isVisible = false; preferredSize = JBUI.size(580, 170) }
    private val instructionsToggle = button(if (initialInstructions.isBlank()) "Add instructions (optional)" else "Edit saved instructions") {
        contextScroll.isVisible = !contextScroll.isVisible
        updateInstructionsLabel()
        window?.pack()
        if (contextScroll.isVisible) context.requestFocusInWindow()
    }
    private val instructionsHint = JBLabel().apply {
        foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
        font = JBUI.Fonts.smallFont()
    }
    private fun updateInstructionsLabel() {
        instructionsToggle.text = when {
            contextScroll.isVisible -> "Hide instructions"
            context.text.isBlank() -> "Add instructions (optional)"
            else -> "Edit saved instructions"
        }
        instructionsHint.text = if (!contextScroll.isVisible && context.text.isNotBlank()) "Saved instructions will be included." else ""
        instructionsHint.isVisible = instructionsHint.text.isNotEmpty()
    }
    val instructions: String get() = context.text.trim()
    var attachmentPath: String? = initialFile
        private set
    private val filename = JBLabel().apply { icon = AllIcons.Actions.Attach }
    private val remove = button("Remove") { attachmentPath = null; updateAttachment() }
    private val attach = button("Attach file (optional)…") {
        if (attachmentPath == null) {
            val chooser = FileChooserDescriptor(true, false, false, false, false, false).apply {
                title = "Attach AI review context"
                description = "Text up to 512 KB; image, PDF or Word document up to 10 MB."
            }
            FileChooser.chooseFile(chooser, project, null) {
                attachmentPath = it.path
                updateAttachment()
            }
        }
    }.apply { icon = AllIcons.Actions.Attach }
    private val attachedFile = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
        border = JBUI.Borders.empty(4, 8)
        add(filename)
        add(remove, BorderLayout.EAST)
    }
    private val attachmentRow = JPanel(BorderLayout()).apply {
        add(attach, BorderLayout.WEST)
        add(attachedFile)
    }
    private val strictScopeOption = StrictScopeOption(initialStrictScope)
    val strictScope: Boolean get() = strictScopeOption.isEnabled && strictScopeOption.isSelected
    init {
        title = "Review PR #$pr with AI"
        setOKButtonText("Start review")
        init()
        updateAttachment()
        updateInstructionsLabel()
        context.document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                strictScopeOption.updateContext(context.text, attachmentPath)
                updateInstructionsLabel()
            }
        })
    }
    private fun updateAttachment() {
        strictScopeOption.updateContext(context.text, attachmentPath)
        filename.text = attachmentPath?.let { Path.of(it).fileName.toString() } ?: "No file attached"
        filename.toolTipText = attachmentPath
        attach.isVisible = attachmentPath == null
        attachedFile.isVisible = attachmentPath != null
        attachmentRow.revalidate()
        attachmentRow.repaint()
    }
    override fun getPreferredFocusedComponent(): JComponent? = if (contextScroll.isVisible) context else null
    override fun createCenterPanel(): JComponent = object : JPanel(com.intellij.ui.components.panels.VerticalLayout(JBUI.scale(10))) {
        override fun getPreferredSize(): Dimension = super.getPreferredSize().apply { width = JBUI.scale(580) }
    }.apply {
        add(AiProviderBranding.label(dev.prostacked.settings.ProStackedToolSettings.get().state.provider))
        add(JBLabel("Review the published changes and generate private draft findings."))
        add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0)).apply { add(instructionsToggle) })
        add(instructionsHint)
        add(contextScroll)
        add(attachmentRow)
        add(strictScopeOption)
        add(dialogParagraph("Strict mode checks changes against your supplied requirements and flags clearly out-of-scope work. Necessary supporting changes are allowed; missing or unclear context is reported, not guessed.").apply {
            font = JBUI.Fonts.smallFont()
            foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
        })
        add(JBLabel("Optional: attach context, or add instructions and reference links.").apply {
            foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
            font = JBUI.Fonts.smallFont()
        })
    }
    override fun doValidate(): ValidationInfo? {
        if (instructions.length > 20_000) {
            contextScroll.isVisible = true
            updateInstructionsLabel(); window?.pack()
            return ValidationInfo("Keep additional context under 20,000 characters.", context)
        }
        attachmentPath?.let { path ->
            runCatching { ReviewAttachment.read(Path.of(path)) }.exceptionOrNull()?.let {
                return ValidationInfo(it.message ?: "Unable to read the attachment.", filename)
            }
        }
        return null
    }
}

internal class StrictScopeOption(initiallySelected: Boolean = false) : com.intellij.ui.components.JBCheckBox("Strict scope review", initiallySelected) {
    fun updateContext(text: String, file: String?) {
        isEnabled = text.isNotBlank() || !file.isNullOrBlank()
        if (!isEnabled) isSelected = false
        toolTipText = if (isEnabled) "Check PR changes against the supplied scope" else "Add instructions or attach a file to enable strict scope review"
    }
}
