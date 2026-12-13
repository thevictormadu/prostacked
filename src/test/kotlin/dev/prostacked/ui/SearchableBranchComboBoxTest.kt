package dev.prostacked.ui

import com.intellij.ide.ui.laf.darcula.ui.DarculaJBPopupComboPopup
import org.junit.jupiter.api.Test
import javax.swing.DefaultListCellRenderer
import javax.swing.SwingUtilities
import kotlin.test.*

class SearchableBranchComboBoxTest {
    @Test fun `native popup has renderer on initial construction and UI reinstall`() {
        SwingUtilities.invokeAndWait {
            val selector = SearchableBranchComboBox(listOf("main", "release/next"))
            assertNotNull(selector.renderer)
            assertIs<DarculaJBPopupComboPopup<*>>(selector.popup)
            assertNotNull(assertNotNull(selector.popup).list.cellRenderer)
            selector.selectedItem = "release/next"
            selector.updateUI()
            assertEquals("release/next", selector.selectedItem)
            assertNotNull(assertNotNull(selector.popup).list.cellRenderer)
            val custom = DefaultListCellRenderer()
            selector.renderer = custom
            selector.updateUI()
            val popupList = assertNotNull(selector.popup).list
            assertSame(custom, popupList.cellRenderer.getListCellRendererComponent(popupList, "main", 0, false, false))
        }
    }
}
