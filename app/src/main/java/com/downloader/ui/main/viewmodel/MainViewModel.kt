package com.downloader.ui.main.viewmodel

import androidx.annotation.StringRes
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.liveData
import androidx.lifecycle.viewModelScope
import com.downloader.R
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadRequest
import com.downloader.core.download.model.SchedulingConfig
import com.downloader.core.settings.SettingsRepository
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
    private val settings: SettingsRepository,
) : ViewModel() {

    /** A one-off message for a toast; resources are resolved by the activity. */
    sealed interface UiMessage {
        data class Text(val text: String) : UiMessage
        data class Resource(@StringRes val resId: Int, val args: List<Any> = emptyList()) : UiMessage
    }

    private val _messages = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = _messages.receiveAsFlow()

    /** The newest download for each URL, so every picture can show its own state. */
    val downloadsByUrl: LiveData<Map<String, Download>> = downloadManager.observeAll()
        .map { downloads -> downloads.distinctBy { it.url }.associateBy { it.url } }
        .asLiveData()

    /** The newest batch, for the progress line in the toolbar. */
    val latestGroup: LiveData<DownloadGroup?> = downloadManager.observeGroups()
        .map { it.firstOrNull() }
        .asLiveData()

    val schedulingConfig: LiveData<SchedulingConfig> = settings.schedulingConfig.asLiveData()

    /** The "Save to" setting for new downloads. */
    val destination: LiveData<Destination> = settings.destination.asLiveData()

    /** [label] is how the destination is described in the confirmation toast. */
    fun setDestination(destination: Destination, label: String) {
        viewModelScope.launch {
            try {
                settings.setDestination(destination)
                _messages.send(UiMessage.Resource(R.string.saving_to, listOf(label)))
            } catch (e: SecurityException) {
                _messages.send(UiMessage.Resource(R.string.folder_unavailable))
            }
        }
    }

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

    fun downloadAll(urls: List<String>, batchName: String) = launchAction {
        if (urls.isEmpty()) return@launchAction
        downloadManager.enqueueAll(urls.map { DownloadRequest(url = it) }, batchName)
        _messages.send(UiMessage.Resource(R.string.batch_queued, listOf(urls.size)))
    }

    fun pauseGroup(group: DownloadGroup) = launchAction { downloadManager.pauseGroup(group.id) }
    fun resumeGroup(group: DownloadGroup) = launchAction { downloadManager.resumeGroup(group.id) }
    fun retryGroup(group: DownloadGroup) = launchAction { downloadManager.retryGroup(group.id) }
    fun cancelGroup(group: DownloadGroup) = launchAction { downloadManager.cancelGroup(group.id) }

    fun setMaxConcurrent(value: Int) = launchAction { settings.setMaxConcurrent(value) }
    fun setWifiOnly(value: Boolean) = launchAction { settings.setWifiOnly(value) }
    fun setWaitWhileBatteryLow(value: Boolean) = launchAction { settings.setWaitWhileBatteryLow(value) }

    fun pause(download: Download) = launchAction { downloadManager.pause(download.id) }
    fun resume(download: Download) = launchAction { downloadManager.resume(download.id) }
    fun retry(download: Download) = launchAction { downloadManager.retry(download.id) }
    fun cancel(download: Download) = launchAction { downloadManager.cancel(download.id) }

    private fun launchAction(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: IllegalArgumentException) {
                _messages.send(UiMessage.Text(e.message ?: "That link can't be downloaded"))
            }
        }
    }
}
