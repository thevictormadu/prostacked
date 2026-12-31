package dev.prostacked.ui

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

internal enum class InstructionScope { RUN, STACK, REPOSITORY }

/** One text per scope. Every tab with text is included, and a dot marks it so nothing is sent unnoticed. */
internal class ReviewInstructionTabs(private val titles: Map<InstructionScope, String>, texts: Map<InstructionScope, String>,
                                     placeholders: Map<InstructionScope, String>, private val changed: () -> Unit) : JBTabbedPane() {
    private val scopes = titles.keys.toList()
    private val areas = scopes.associateWith { scope ->
        JBTextArea(texts[scope].orEmpty(), 4, 42).apply {
            lineWrap = true
            wrapStyleWord = true
            border = JBUI.Borders.empty(8)
            emptyText.text = placeholders.getValue(scope)
            accessibleContext.accessibleName = "Instructions for ${titles.getValue(scope).replaceFirstChar(Char::lowercase)}"
        }
    }
    init {
        tabComponentInsets = JBUI.emptyInsets()
        scopes.forEach { addTab("", JBScrollPane(areas.getValue(it)).apply { border = JBUI.Borders.empty() }) }
        updateTitles()
        areas.values.forEach { area -> area.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) { updateTitles(); changed() }
        }) }
    }
    val area get() = areas.getValue(scopes[selectedIndex.coerceAtLeast(0)])
    fun text(scope: InstructionScope) = areas[scope]?.text?.trim().orEmpty()
    val totalLength get() = scopes.sumOf { text(it).length }
    private fun updateTitles() = scopes.forEachIndexed { index, scope ->
        setTitleAt(index, titles.getValue(scope) + if (text(scope).isEmpty()) "" else " •")
    }
}

/** Says which instructions the AI will follow. [choices] lets the user leave single files out. */
internal class InstructionFilesSummary(private var excluded: Set<String>, private val none: String) {
    private var files: List<String>? = null
    private var ownInstructions = false
    val label = JBLabel("Looking for instruction files…").apply { font = JBUI.Fonts.smallFont(); foreground = UIUtil.getContextHelpForeground() }
    val choices: JPanel = object : JPanel(VerticalLayout(JBUI.scale(2))) {
        override fun getPreferredSize() = if (isVisible) super.getPreferredSize() else java.awt.Dimension()
    }.apply { isVisible = false }
    fun excluded() = excluded
    fun show(paths: List<String>) {
        files = paths
        choices.removeAll()
        choices.isVisible = paths.isNotEmpty()
        if (paths.isNotEmpty()) choices.add(JBLabel("Instruction files"))
        paths.forEach { path ->
            choices.add(JBCheckBox(path, path !in excluded).apply {
                addActionListener { excluded = if (isSelected) excluded - path else excluded + path; update() }
            })
        }
        update()
    }
    fun ownInstructions(present: Boolean) { ownInstructions = present; update() }
    private fun update() {
        val found = files ?: return
        val used = listOfNotNull("your repository instructions".takeIf { ownInstructions }) + found.filter { it !in excluded }
        label.text = when {
            used.isNotEmpty() -> "Follows " + used.take(3).joinToString() + if (used.size > 3) " and ${used.size - 3} more" else ""
            found.isNotEmpty() -> "All instruction files are left out"
            else -> none
        }
        label.toolTipText = used.takeIf { it.isNotEmpty() }?.joinToString("<br>", "<html>", "</html>") { com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(it) }
    }
}
