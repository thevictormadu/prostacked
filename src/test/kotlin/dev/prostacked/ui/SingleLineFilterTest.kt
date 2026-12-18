package dev.prostacked.ui

import org.junit.jupiter.api.Test
import javax.swing.JTextArea
import javax.swing.text.AbstractDocument
import kotlin.test.assertEquals

class SingleLineFilterTest {
    @Test fun `pasted line breaks in a PR title become single spaces`() {
        val title = JTextArea().apply { (document as AbstractDocument).documentFilter = SingleLineFilter }
        title.text = "Fix vulns\n\n  in deps\r\nnow"
        assertEquals("Fix vulns in deps now", title.text)
        title.select(4, 9); title.replaceSelection("a\nb")
        assertEquals("Fix a b in deps now", title.text)
    }
}
