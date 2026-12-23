package dev.prostacked.settings

import com.intellij.mock.MockApplication
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.client.ClientSessionsManager
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ExperimentalUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import javax.swing.SwingUtilities

// Rider 2026.3 delegates panel construction to an application service that doesn't
// exist in the 2025.1 SDK. Both paths run the same assertions on the EDT.
internal fun onSettingsEdt(test: () -> Unit) = SwingUtilities.invokeAndWait {
    if (ApplicationManager.getApplication() != null) return@invokeAndWait test()
    val service = try {
        Class.forName("com.intellij.ui.dsl.builder.KotlinUiDslService")
    } catch (_: ClassNotFoundException) {
        return@invokeAndWait test()
    }
    val lifetime = Disposer.newDisposable()
    try {
        val app = MockApplication.setUp(lifetime)
        fun <T : Any> register(type: Class<T>, implementation: String) {
            app.registerService(type, Class.forName(implementation).asSubclass(type))
        }
        register(service, "com.intellij.ui.dsl.builder.impl.KotlinUiDslServiceImpl")
        // The DSL looks up the theme for comments and the client OS for browse shortcuts.
        register(ExperimentalUI::class.java, "com.intellij.ui.ExperimentalUIImpl")
        val job = Job()
        Disposer.register(lifetime) { job.cancel() }
        app.registerService(CoroutineScope::class.java, CoroutineScope(job))
        app.registerService(ClientSessionsManager::class.java)
        test()
    } finally {
        Disposer.dispose(lifetime)
    }
}
