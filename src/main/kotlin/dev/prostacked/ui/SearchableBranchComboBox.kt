package dev.prostacked.ui

import com.intellij.ide.ui.laf.darcula.ui.DarculaComboBoxUI
import com.intellij.ide.ui.laf.darcula.ui.DarculaJBPopupComboPopup
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.popup.list.ComboBoxPopup
import javax.swing.plaf.basic.ComboPopup

/** Configure the native popup itself: Rider's mouse handler opens it directly. */
internal class SearchableBranchComboBox(branches: List<String>, secondary: (String) -> String? = { null }) : ComboBox<String>(branches.toTypedArray()) {
    init {
        renderer = object : com.intellij.ui.ColoredListCellRenderer<String>() {
            override fun customizeCellRenderer(list: javax.swing.JList<out String>, value: String?, index: Int, selected: Boolean, focus: Boolean) {
                icon = com.intellij.icons.AllIcons.Vcs.Branch
                append(value.orEmpty())
                // The closed combo shows just the name; the popup rows add the muted detail.
                if (index >= 0) value?.let(secondary)?.let { append("  $it", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES) }
            }
        }
    }
    override fun updateUI() {
        setUI(object : DarculaComboBoxUI() {
            override fun installDefaults() {
                super.installDefaults()
                // Non-IDE look and feels (headless tests) define no combo padding.
                if (padding == null) padding = com.intellij.util.ui.JBUI.insets(1, 6)
            }
            override fun createPopup(): ComboPopup {
                // BasicComboBoxUI creates its popup before installing a default renderer.
                // Rider's native popup copies that renderer into a JBList immediately.
                if (comboBox.renderer == null) comboBox.renderer = createRenderer()
                return object : DarculaJBPopupComboPopup<Any>(comboBox) {
                    override fun createPopup(selected: Any?): ComboBoxPopup<Any> = super.createPopup(selected).apply {
                        setSpeedSearchAlwaysShown()
                        setSpeedSearchEmptyText("Search branches")
                    }
                }
            }
        })
    }
}
