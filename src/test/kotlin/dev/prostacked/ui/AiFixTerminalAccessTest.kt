package dev.prostacked.ui

import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabBuilder
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals

class AiFixTerminalAccessTest {
    private class HiddenBuilder(delegate: TerminalToolWindowTabBuilder) : TerminalToolWindowTabBuilder by delegate

    @Test fun `optional terminal setting works on a non-public builder implementation`() {
        var restoration: Boolean? = null
        val api = TerminalToolWindowTabBuilder::class.java
        val proxy = Proxy.newProxyInstance(api.classLoader, arrayOf(api)) { instance, method, args ->
            if (method.name == "restoreOnProjectReopen") restoration = args[0] as Boolean
            instance
        } as TerminalToolWindowTabBuilder
        disableAiTerminalRestoration(HiddenBuilder(proxy))
        if (api.methods.any { it.name == "restoreOnProjectReopen" }) assertEquals(false, restoration)
        else assertEquals(null, restoration)
    }
}
