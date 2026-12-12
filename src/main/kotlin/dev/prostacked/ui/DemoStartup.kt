package dev.prostacked.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindowManager
import java.nio.file.Path

class DemoStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        if (!java.lang.Boolean.getBoolean("prostacked.demo")) return
        ApplicationManager.getApplication().invokeLater {
            val service = WorkspaceService.get(project)
            service.connect(Path.of(project.basePath ?: return@invokeLater))
            ToolWindowManager.getInstance(project).getToolWindow("ProStacked")?.show()
            service.state.pulls.firstOrNull()?.let(service::openReview)
        }
    }
}
