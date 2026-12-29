package dev.prostacked.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindowManager
import java.nio.file.Path

class DemoStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (PullRequestNavigation.pending(project) != null) {
            ApplicationManager.getApplication().invokeLater {
                if (project.isDisposed) return@invokeLater
                val root = project.basePath?.let(Path::of) ?: return@invokeLater
                PullRequestNavigation.resume(project, root)
                ToolWindowManager.getInstance(project).getToolWindow("ProStacked")?.show()
            }
        }
        if (!isDemoProject(project.basePath)) return
        ApplicationManager.getApplication().invokeLater {
            val service = WorkspaceService.get(project)
            service.connect(Path.of(project.basePath ?: return@invokeLater))
            ToolWindowManager.getInstance(project).getToolWindow("ProStacked")?.show()
        }
    }
}

/** `prostacked.demo` holds the demo folder path; `true` keeps the old sandbox-wide behaviour. */
internal fun isDemoProject(basePath: String?, setting: String? = System.getProperty("prostacked.demo")): Boolean = when {
    setting.isNullOrBlank() || setting.equals("false", true) -> false
    setting.equals("true", true) -> true
    basePath == null -> false
    else -> runCatching { Path.of(basePath).toRealPath() == Path.of(setting).toRealPath() }.getOrDefault(false)
}
