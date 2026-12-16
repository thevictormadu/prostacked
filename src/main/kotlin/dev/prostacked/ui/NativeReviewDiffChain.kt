package dev.prostacked.ui

import com.intellij.diff.chains.DiffRequestProducer
import com.intellij.diff.chains.DiffRequestProducerException
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.impl.CacheDiffRequestChainProcessor
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.util.DiffUserDataKeysEx
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionGroupWrapper
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolder
import dev.prostacked.core.ChangedFile

/** Native producers are loaded on demand by IntelliJ's cancellable, cached diff processor. */
internal class ReviewDiffRequestProducer(val file: ChangedFile, private val load: (ProgressIndicator) -> DiffRequest) : DiffRequestProducer {
    override fun getName() = file.path
    override fun process(context: UserDataHolder, indicator: ProgressIndicator): DiffRequest {
        indicator.checkCanceled()
        return try {
            load(indicator).also { indicator.checkCanceled() }
        } catch (cancelled: ProcessCanceledException) {
            throw cancelled
        } catch (error: Exception) {
            throw DiffRequestProducerException("Could not load ${file.path}: ${error.message}", error)
        }
    }
}

internal fun reviewDiffChain(files: List<ChangedFile>, selectedPath: String?, load: (ChangedFile, ProgressIndicator) -> DiffRequest): SimpleDiffRequestChain {
    val ordered = files.sortedBy { it.path }
    val producers = ordered.map { file -> ReviewDiffRequestProducer(file) { indicator -> load(file, indicator) } }
    return SimpleDiffRequestChain.fromProducers(producers, ordered.indexOfFirst { it.path == selectedPath }.coerceAtLeast(0))
}

internal class NativeReviewDiffProcessor(project: Project, chain: SimpleDiffRequestChain, private val editSource: AnAction?,
                                         private val selected: (ChangedFile) -> Unit) :
    CacheDiffRequestChainProcessor(project, chain) {
    val selectedPath: String? get() = (currentRequestProvider as? ReviewDiffRequestProducer)?.file?.path

    override fun getNavigationActions(): List<AnAction> {
        val navigation = super.getNavigationActions()
        val edit = editSource ?: return navigation
        // Keep the IDE's navigation order while routing Edit through the PR checkout.
        val nativeEdit = ActionManager.getInstance().getAction("Diff.OpenInEditor")
        val index = navigation.indexOfFirst { it === nativeEdit }
        return navigation.toMutableList().apply {
            if (index >= 0) set(index, edit)
            else add(indexOfFirst { it is Separator }.takeIf { it >= 0 } ?: size, edit)
        }
    }

    override fun createGoToChangeAction(): AnAction {
        val nativePicker = super.createGoToChangeAction()
        if (nativePicker !is ActionGroup) return nativePicker
        return object : ActionGroupWrapper(nativePicker) {
            init {
                templatePresentation.icon = null
                templatePresentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
            }
            override fun update(e: AnActionEvent) {
                super.update(e)
                val requests = requestChain.requests
                val index = requests.indexOf(currentRequestProvider)
                e.presentation.apply {
                    text = "${if (index >= 0) index + 1 else 0}/${requests.size} files"
                    description = "Choose a changed file"
                    icon = null
                    putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
                }
            }
        }
    }

    // Both the native picker and next/previous-file navigation reach this method.
    override fun updateRequest(force: Boolean, scrollToChange: DiffUserDataKeysEx.ScrollToPolicy?) {
        (currentRequestProvider as? ReviewDiffRequestProducer)?.file?.let(selected)
        super.updateRequest(force, scrollToChange)
    }
}
