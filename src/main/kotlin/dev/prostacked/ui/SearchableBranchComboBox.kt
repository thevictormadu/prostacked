package dev.prostacked.ui

import com.intellij.ide.ui.laf.darcula.ui.DarculaComboBoxUI
import com.intellij.ide.ui.laf.darcula.ui.DarculaJBPopupComboPopup
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.popup.list.ComboBoxPopup
import javax.swing.plaf.basic.ComboPopup

/** Configure the native popup itself: Rider's mouse handler opens it directly. */
internal class SearchableBranchComboBox(branches: List<String>) : ComboBox<String>(branches.toTypedArray()) {
    override fun updateUI() {
        setUI(object : DarculaComboBoxUI() {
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
