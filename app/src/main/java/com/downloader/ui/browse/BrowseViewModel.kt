package com.downloader.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadRequest
import com.downloader.data.model.PicsumPhoto
import com.downloader.data.repository.PicsumRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class BrowseViewModel @Inject constructor(
    repository: PicsumRepository,
    private val downloadManager: DownloadManager,
) : ViewModel() {

    val photos: Flow<PagingData<PicsumPhoto>> = repository.photos().cachedIn(viewModelScope)

    /** The newest download per URL, so each tile can show "Saved" or its progress. */
    val downloadsByUrl: StateFlow<Map<String, Download>> = downloadManager.observeAll()
        .map { all -> all.distinctBy { it.url }.associateBy { it.url } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Selected photos by id, in the order they were picked. */
    private val _selection = MutableStateFlow<Map<String, PicsumPhoto>>(linkedMapOf())
    val selection: StateFlow<Map<String, PicsumPhoto>> = _selection

    private val _queued = Channel<Int>(Channel.BUFFERED)
    val queued: Flow<Int> = _queued.receiveAsFlow()

    fun toggle(photo: PicsumPhoto) = _selection.update { current ->
        LinkedHashMap(current).apply { if (remove(photo.id) == null) put(photo.id, photo) }
    }

    fun clearSelection() = _selection.update { linkedMapOf() }

    fun downloadSelected() {
        val photos = _selection.value.values.toList()
        if (photos.isEmpty()) return
        clearSelection()
        viewModelScope.launch {
            if (photos.size == 1) {
                downloadManager.enqueue(DownloadRequest(photos.single().downloadUrl))
            } else {
                downloadManager.enqueueAll(photos.map { DownloadRequest(it.downloadUrl) }, "${photos.size} Picsum photos")
            }
            _queued.send(photos.size)
        }
    }
}
