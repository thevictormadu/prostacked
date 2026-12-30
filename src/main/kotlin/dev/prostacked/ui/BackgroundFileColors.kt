package dev.prostacked.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.FileColorManager
import com.intellij.util.concurrency.AppExecutorUtil
import java.awt.Color
import java.nio.file.Path

/**
 * Colors for painting. A scope color can require indexing, so painting only reads the last known value;
 * missing or old ones are looked up together in the background. Re-checking on later paints picks up
 * changed settings, scopes and branches without listeners. Use from the UI thread.
 */
internal class PaintedColors<K>(
    private val lookup: (Set<K>, done: (Map<K, Color?>?) -> Unit) -> Unit,
    private val changed: () -> Unit,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Entry(val color: Color?, val checked: Long)
    private val known = mutableMapOf<K, Entry>()
    private val wanted = linkedSetOf<K>()
    private var running = false

    fun colorFor(key: K): Color? {
        val entry = known[key]
        if ((entry == null || now() - entry.checked >= RECHECK_MILLIS) && wanted.add(key)) start()
        return entry?.color
    }

    private fun start() {
        if (running) return
        running = true
        // Let the rest of this paint add its rows, so one lookup covers them all.
        javax.swing.SwingUtilities.invokeLater {
            val batch = wanted.toSet()
            lookup(batch) { found ->
                running = false
                wanted.removeAll(batch)
                val checked = now()
                // A failed lookup keeps the old colors and waits before trying again.
                val different = batch.count { key ->
                    val old = known[key]?.color
                    val color = if (found == null) old else found[key]
                    known[key] = Entry(color, checked)
                    color != old
                }
                if (wanted.isNotEmpty()) start()
                if (different > 0) changed()
            }
        }
    }

    companion object { const val RECHECK_MILLIS = 2_000L }
}

internal fun projectFileColors(project: Project, parent: Disposable, changed: () -> Unit) = PaintedColors<Path>({ files, done ->
    ReadAction.nonBlocking<Map<Path, Color?>> {
        val colors = FileColorManager.getInstance(project)
        if (!colors.isEnabled || !colors.isEnabledForProjectView) emptyMap()
        else files.associateWith { path -> LocalFileSystem.getInstance().findFileByNioFile(path)?.let(colors::getFileColor) }
    }.expireWith(parent).finishOnUiThread(ModalityState.any()) { done(it) }
        .submit(AppExecutorUtil.getAppExecutorService())
        .onError { javax.swing.SwingUtilities.invokeLater { done(null) } }
}, changed)
