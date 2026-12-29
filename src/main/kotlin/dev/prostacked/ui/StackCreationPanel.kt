package dev.prostacked.ui

import com.intellij.openapi.Disposable
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import dev.prostacked.core.PrStack
import java.awt.BorderLayout
import javax.swing.JPanel

internal class StackCreationPanel(
    private val service: WorkspaceService,
    private val created: (PrStack) -> Unit,
) : JPanel(BorderLayout(0, JBUI.scale(10))), Disposable {
    private val actions = StackWorkspaceActions(service)
    private var composer: StackComposerPanel? = null
    private val status = JBLabel().apply { putClientProperty("html.disable", true) }
    private val cancel = ActionLink("Cancel") { service.cancel() }
    private val retry = ActionLink("Retry") { load() }
    private val create = button("Create stack") {
        composer?.let { actions.submitComposer(null, it, created) }
    }.apply {
        putClientProperty(com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI.DEFAULT_STYLE_KEY, true)
    }
    private val unsubscribe: () -> Unit

    init {
        border = JBUI.Borders.empty(10, 12)
        add(JBLabel("New Stack").apply { font = JBFont.label().asBold() }, BorderLayout.NORTH)
        add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(create, BorderLayout.WEST)
            add(status)
            add(row(cancel, retry), BorderLayout.EAST)
        }, BorderLayout.SOUTH)
        unsubscribe = service.listen(::render)
        load()
    }

    private fun load() {
        actions.loadComposer(null) { form ->
            composer = form
            form.onPlanChanged = { render(service.state) }
            add(form)
            render(service.state)
        }
    }

    private fun render(state: WorkspaceState) {
        composer?.isVisible = !state.busy
        create.isVisible = composer != null && !state.busy
        create.isEnabled = composer?.baseProblem() == null
        retry.isVisible = composer == null && !state.busy
        cancel.isVisible = state.busy
        status.icon = if (state.busy) AnimatedIcon.Default.INSTANCE else null
        status.text = if (state.busy || composer == null) state.message else ""
        status.toolTipText = status.text
        revalidate()
        repaint()
    }

    fun hasUnsavedChanges() = composer?.hasUnsavedChanges() == true
    override fun dispose() = unsubscribe()
}
