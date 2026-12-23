package dev.prostacked.ui

import dev.prostacked.core.*
import java.awt.event.HierarchyEvent
import javax.swing.*

/** A custom ID remains usable even when the CLI is offline or doesn't support discovery. */
internal class ReviewModelPicker(private val provider: AiProvider, private val runner: ProcessRunner, private val discoverEnabled: Boolean = true) :
    JComboBox<String>(arrayOf("CLI default")) {
    var text: String
        get() = getEditor().item.toString().trim().let { if (it == "CLI default") "" else it }
        set(value) { setSelectedItem(value.ifBlank { "CLI default" }) }
    private var loading = false
    private var loaded = false
    /** Called with true when a model lookup starts and false when it ends. */
    var loadingChanged: (Boolean) -> Unit = {}
    init {
        setEditable(true)
        getAccessibleContext().accessibleName = "${provider.label} model"
        setPrototypeDisplayValue("xxxxxxxxxxxxxxxxxxxx")
        addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && isShowing) discover()
        }
    }
    fun refreshModels() {
        val current = text
        loaded = false
        while (itemCount > 1) removeItemAt(itemCount - 1)
        text = current
        if (isShowing) discover()
    }
    private fun discover() {
        if (!discoverEnabled || !isEnabled || loading || loaded) return
        loading = true; loadingChanged(true)
        toolTipText = "Loading models from ${provider.label}…"
        object : SwingWorker<List<String>, Unit>() {
            override fun doInBackground() = runCatching { discoverReviewModels(provider, runner) }.getOrDefault(emptyList())
            override fun done() {
                loading = false; loadingChanged(false)
                val ids = get()
                loaded = ids.isNotEmpty()
                toolTipText = if (loaded) "Choose a model or enter its ID" else "Model list unavailable. Use CLI default or enter a model ID."
                val choice = text
                ids.forEach { addItem(it) }
                if (text != choice) text = choice
            }
        }.execute()
    }
}
