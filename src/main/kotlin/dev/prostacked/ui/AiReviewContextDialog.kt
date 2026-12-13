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
    private val project: Project, pr: Int, initialInstructions: String, initialFile: String?,
) : DialogWrapper(project) {
    private val context = JBTextArea(initialInstructions, 7, 48).apply {
        lineWrap = true
        wrapStyleWord = true
        border = JBUI.Borders.empty(8)
        emptyText.text = "Review instructions, requirements, wiki or spec links…"
        accessibleContext.accessibleName = "Additional review context"
    }
    val instructions: String get() = context.text.trim()
    var attachmentPath: String? = initialFile
        private set
    private val filename = JBLabel().apply { icon = AllIcons.Actions.Attach }
    private val remove = button("Remove") { attachmentPath = null; updateAttachment() }
    private val attach = button("Attach file…") {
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
    init {
        title = "Review PR #$pr with AI"
        setOKButtonText("Start review")
        init()
        updateAttachment()
    }
    private fun updateAttachment() {
        filename.text = attachmentPath?.let { Path.of(it).fileName.toString() } ?: "No file attached"
        filename.toolTipText = attachmentPath
        attach.isVisible = attachmentPath == null
        attachedFile.isVisible = attachmentPath != null
        attachmentRow.revalidate()
        attachmentRow.repaint()
    }
    override fun getPreferredFocusedComponent() = context
    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(10))).apply {
        preferredSize = Dimension(JBUI.scale(560), JBUI.scale(260))
        add(JBLabel("Add instructions or reference links (optional)"), BorderLayout.NORTH)
        add(JBScrollPane(context))
        add(JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(attachmentRow, BorderLayout.NORTH)
            add(JBLabel("For private links, include the relevant excerpt or attach an export.").apply {
                foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground()
                font = JBUI.Fonts.smallFont()
            }, BorderLayout.SOUTH)
        }, BorderLayout.SOUTH)
    }
    override fun doValidate(): ValidationInfo? {
        if (instructions.length > 20_000) return ValidationInfo("Keep additional context under 20,000 characters.", context)
        attachmentPath?.let { path ->
            runCatching { ReviewAttachment.read(Path.of(path)) }.exceptionOrNull()?.let {
                return ValidationInfo(it.message ?: "Unable to read the attachment.", filename)
            }
        }
        return null
    }
}
