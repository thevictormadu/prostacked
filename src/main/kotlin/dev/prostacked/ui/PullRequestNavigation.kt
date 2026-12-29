package dev.prostacked.ui

import com.intellij.ide.impl.ProjectUtil
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.vcs.CheckoutProvider
import com.intellij.openapi.vcs.VcsKey
import com.intellij.openapi.vfs.LocalFileSystem
import git4idea.checkout.GitCheckoutProvider
import git4idea.checkout.GitCloneDialog
import git4idea.commands.Git
import git4idea.repo.GitRepositoryManager
import dev.prostacked.core.PullRequestLink
import java.io.File
import java.nio.file.Path

internal object PullRequestNavigation {
    private fun matches(root: Path, link: PullRequestLink): Boolean = runCatching {
        val process = ProcessBuilder("git", "-C", root.toString(), "remote", "-v").redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor() == 0 && output.lineSequence().any { line ->
            val url = line.trim().split(Regex("\\s+")).getOrNull(1)
            url != null && PullRequestLink.remoteSlug(url).equals(link.slug, ignoreCase = true)
        }
    }.getOrDefault(false)

    private fun key(path: Path) = "prostacked.pendingPr." + path.toAbsolutePath().normalize()
    private fun recentKey(link: PullRequestLink) = "prostacked.repo." + link.slug.lowercase()
    fun remember(path: Path, link: PullRequestLink) {
        PropertiesComponent.getInstance().setValue(key(path), "https://github.com/${link.slug}/pull/${link.number}")
        PropertiesComponent.getInstance().setValue(recentKey(link), path.toAbsolutePath().normalize().toString())
    }
    fun pending(project: Project): PullRequestLink? = project.basePath?.let {
        PropertiesComponent.getInstance().getValue(key(Path.of(it)))
    }?.let(PullRequestLink::parse)
    fun clear(project: Project) {
        project.basePath?.let { PropertiesComponent.getInstance().unsetValue(key(Path.of(it))) }
    }

    fun open(project: Project, link: PullRequestLink) {
        val open = ProjectManager.getInstance().openProjects.firstOrNull { candidate ->
            GitRepositoryManager.getInstance(candidate).repositories.any { repo ->
                repo.remotes.any { remote -> remote.urls.any { PullRequestLink.remoteSlug(it).equals(link.slug, true) } }
            }
        }
        if (open != null) {
            val root = GitRepositoryManager.getInstance(open).repositories.firstOrNull { repo ->
                repo.remotes.any { remote -> remote.urls.any { PullRequestLink.remoteSlug(it).equals(link.slug, true) } }
            }?.root?.path?.let(Path::of) ?: return
            remember(root, link)
            if (open !== project) ProjectUtil.focusProjectWindow(open, true)
            resume(open, root)
            com.intellij.openapi.wm.ToolWindowManager.getInstance(open).getToolWindow("ProStacked")?.show()
            return
        }
        val choices = arrayOf("Locate existing project…", "Clone repository…", "Cancel")
        when (com.intellij.openapi.ui.Messages.showDialog(project, "Open ${link.slug} to review PR #${link.number}.",
            "Open PR from URL", choices, 1, com.intellij.openapi.ui.Messages.getQuestionIcon())) {
            0 -> locate(project, link)
            1 -> clone(project, link)
        }
    }

    private fun locate(project: Project, link: PullRequestLink) {
        val remembered = PropertiesComponent.getInstance().getValue(recentKey(link))?.let(Path::of)
        if (remembered != null && java.nio.file.Files.isDirectory(remembered) && matches(remembered, link)) {
            val choice = com.intellij.openapi.ui.Messages.showYesNoDialog(project,
                "Open the remembered project at $remembered?", "Locate Existing Project",
                "Open Project", "Browse…", com.intellij.openapi.ui.Messages.getQuestionIcon())
            if (choice == com.intellij.openapi.ui.Messages.YES) {
                openProject(project, remembered, link)
                return
            }
        }
        val folder = FileChooser.chooseFile(FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .withTitle("Locate ${link.slug}"), project, null) ?: return
        val path = Path.of(folder.path)
        if (!matches(path, link)) {
            com.intellij.openapi.ui.Messages.showErrorDialog(project, "This folder has no remote matching ${link.slug}.", "Project Does Not Match")
            return
        }
        openProject(project, path, link)
    }

    private fun clone(project: Project, link: PullRequestLink) {
        val dialog = GitCloneDialog(project, link.cloneUrl)
        if (!dialog.showAndGet()) return
        if (!PullRequestLink.remoteSlug(dialog.sourceRepositoryURL).equals(link.slug, true)) {
            com.intellij.openapi.ui.Messages.showErrorDialog(project, "Clone the repository for ${link.slug} to open this PR.", "Repository Does Not Match")
            return
        }
        val parent = LocalFileSystem.getInstance().refreshAndFindFileByPath(dialog.parentDirectory) ?: return
        GitCheckoutProvider.clone(project, Git.getInstance(), object : CheckoutProvider.Listener {
            override fun directoryCheckedOut(directory: File, vcs: VcsKey) {
                com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                    openProject(project, directory.toPath(), link)
                }
            }
            override fun checkoutCompleted() {}
        }, parent, dialog.sourceRepositoryURL, dialog.directoryName, dialog.parentDirectory)
    }

    private fun openProject(project: Project, path: Path, link: PullRequestLink) {
        remember(path, link)
        if (ProjectUtil.openOrImport(path, project, true) == null) {
            PropertiesComponent.getInstance().unsetValue(key(path))
            com.intellij.openapi.ui.Messages.showErrorDialog(project, "Could not open the project.", "Open PR from URL")
        }
    }

    fun resume(project: Project, root: Path) {
        val link = pending(project) ?: return
        WorkspaceService.get(project).openLinkedPull(root, link) { clear(project) }
    }
}
