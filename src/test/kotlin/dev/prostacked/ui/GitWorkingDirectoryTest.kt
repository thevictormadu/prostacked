package dev.prostacked.ui

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class GitWorkingDirectoryTest {
    @TempDir lateinit var root: Path
    @Test fun `plain projects do not trigger repository discovery`() {
        assertFalse(isGitWorkingDirectory(root))
    }
    @Test fun `repository subdirectories are supported`() {
        Files.createDirectory(root.resolve(".git"))
        assertTrue(isGitWorkingDirectory(Files.createDirectories(root.resolve("nested/project"))))
    }
    @Test fun `worktree git files are supported`() {
        Files.writeString(root.resolve(".git"), "gitdir: /example/worktree")
        assertTrue(isGitWorkingDirectory(root))
    }
}
