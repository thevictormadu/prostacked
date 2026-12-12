package dev.prostacked.ui

import java.nio.file.Files
import java.nio.file.Path

/** Covers project subdirectories and worktrees, whose .git entry is a file. */
internal fun isGitWorkingDirectory(path: Path): Boolean =
    generateSequence(path.toAbsolutePath().normalize()) { it.parent }
        .any { Files.exists(it.resolve(".git")) }
