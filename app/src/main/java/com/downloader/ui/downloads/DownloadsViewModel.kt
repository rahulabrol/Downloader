package com.downloader.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadGroup
import com.downloader.di.module.ApplicationScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val downloadManager: DownloadManager,
    @ApplicationScope private val appScope: CoroutineScope,
) : ViewModel() {

    private val filter = MutableStateFlow(DownloadsFilter())
    private val selection = MutableStateFlow(emptySet<Long>())

    /** Rows swiped away whose action waits behind an Undo snackbar. */
    private val hidden = MutableStateFlow(emptySet<Long>())
    private val pending = ConcurrentHashMap<Long, Job>()

    val state: StateFlow<DownloadsUiState> = combine(
        downloadManager.observeAll(),
        downloadManager.observeGroups(),
        filter,
        hidden,
        selection,
    ) { all, groups, filter, hidden, selection ->
        DownloadsLogic.build(all, groups, filter, hidden, selection)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    // --- Filters ---

    fun setStatusFilter(status: StatusFilter) = filter.update { it.copy(status = status) }

    fun setCategoryFilter(category: DownloadCategory?) = filter.update { it.copy(category = category) }

    // --- One download ---

    fun pause(d: Download) = launch { downloadManager.pause(d.id) }
    fun resume(d: Download) = launch { downloadManager.resume(d.id) }
    fun retry(d: Download) = launch { downloadManager.retry(d.id) }
    fun cancel(d: Download) = launch { downloadManager.cancel(d.id) }

    /**
     * Hides the row now and cancels or removes it after [UNDO_WINDOW_MS] unless [undoDismiss] is
     * called. Runs in the app scope so leaving the screen does not lose the action.
     */
    fun dismiss(d: Download) {
        hidden.update { it + d.id }
        selection.update { it - d.id }
        pending.remove(d.id)?.cancel()
        pending[d.id] = appScope.launch {
            delay(UNDO_WINDOW_MS)
            if (DownloadsLogic.isActive(d)) downloadManager.cancel(d.id) else downloadManager.remove(listOf(d.id))
            pending.remove(d.id)
            hidden.update { it - d.id }
        }
    }

    fun undoDismiss(d: Download) {
        pending.remove(d.id)?.cancel()
        hidden.update { it - d.id }
    }

    // --- Batches ---

    fun pauseBatch(group: DownloadGroup) = launch { downloadManager.pauseGroup(group.id) }
    fun resumeBatch(group: DownloadGroup) = launch { downloadManager.resumeGroup(group.id) }
    fun cancelBatch(group: DownloadGroup) = launch { downloadManager.cancelGroup(group.id) }

    // --- Selection ---

    fun toggleSelection(d: Download) = selection.update { if (d.id in it) it - d.id else it + d.id }
    fun selectAll() = selection.update { state.value.items.mapTo(HashSet()) { it.id } }
    fun clearSelection() = selection.update { emptySet() }

    fun pauseSelected() = forSelected { downloadManager.pause(it) }
    fun resumeSelected() = forSelected { downloadManager.resume(it) }

    fun removeSelected(deleteFiles: Boolean) {
        val ids = selection.value.toList()
        clearSelection()
        launch { downloadManager.remove(ids, deleteFiles) }
    }

    private fun forSelected(action: suspend (Long) -> Unit) {
        val ids = selection.value.toList()
        clearSelection()
        launch { ids.forEach { action(it) } }
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    companion object {
        const val UNDO_WINDOW_MS = 4_000L
    }
}
