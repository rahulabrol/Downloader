package com.downloader.ui.main.viewmodel

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadRequest
import com.downloader.data.repository.MainRepository
import com.downloader.utils.Resource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Created by Rahul Abrol on 4/9/20.
 */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val mainRepository: MainRepository,
    private val downloadManager: DownloadManager,
) : ViewModel() {

    private val _messages = Channel<String>(Channel.BUFFERED)

    /** One-off messages for a toast. */
    val messages: Flow<String> = _messages.receiveAsFlow()

    /** The newest download for each URL, so every picture can show its own state. */
    val downloadsByUrl: LiveData<Map<String, Download>> = downloadManager.observeAll()
        .map { downloads -> downloads.distinctBy { it.url }.associateBy { it.url } }
        .asLiveData()

    fun getUsers() = liveData(Dispatchers.IO) {
        emit(Resource.loading(data = null))
        try {
            emit(Resource.success(data = mainRepository.getImage().body()))
        } catch (exception: Exception) {
            emit(Resource.error(data = null, message = exception.message ?: "Error Occurred!"))
        }
    }

    fun download(url: String) = launchAction {
        downloadManager.enqueue(DownloadRequest(url = url))
    }

    fun pause(download: Download) = launchAction { downloadManager.pause(download.id) }
    fun resume(download: Download) = launchAction { downloadManager.resume(download.id) }
    fun retry(download: Download) = launchAction { downloadManager.retry(download.id) }
    fun cancel(download: Download) = launchAction { downloadManager.cancel(download.id) }

    private fun launchAction(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: IllegalArgumentException) {
                _messages.send(e.message ?: "That link can't be downloaded")
            }
        }
    }
}
