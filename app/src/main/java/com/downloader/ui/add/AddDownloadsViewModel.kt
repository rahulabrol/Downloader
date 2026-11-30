package com.downloader.ui.add

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.LinkExtractor
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.DownloadRequest
import com.downloader.core.download.model.NetworkPolicy
import com.downloader.core.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

data class AddDownloadsState(
    val text: String = "",
    val links: List<String> = emptyList(),
    val batchName: String = "",
    val batchNameEdited: Boolean = false,
    /** Only offered for a single link. */
    val fileName: String = "",
    val destination: Destination = Destination.ByFileType,
    val wifiOnly: Boolean = false,
    /** The Settings switch; when on, every download waits for Wi-Fi anyway. */
    val wifiOnlyEverywhere: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
) {
    val canSubmit get() = links.isNotEmpty() && !submitting
}

/** Pure helpers for the sheet, tested on the JVM. */
object AddDownloadsLogic {
    /** "3 files from example.org" when they share a host, otherwise "3 links". */
    fun suggestedBatchName(links: List<String>): String {
        val hosts = links.mapNotNull { it.toHttpUrlOrNull()?.host?.removePrefix("www.") }.distinct()
        return if (hosts.size == 1) "${links.size} files from ${hosts.single()}" else "${links.size} links"
    }

    fun submitLabel(count: Int) = when (count) {
        0, 1 -> "Download"
        else -> "Download $count files"
    }

    fun linksSummary(count: Int) = when (count) {
        0 -> "Paste one link per line, or any text that contains links"
        1 -> "1 link found"
        else -> "$count links found · downloads as one batch"
    }
}

@HiltViewModel
class AddDownloadsViewModel @Inject constructor(
    private val downloadManager: DownloadManager,
    private val settings: SettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AddDownloadsState())
    val state: StateFlow<AddDownloadsState> = _state

    /** Emits how many files were queued, so the screen can close the sheet and confirm. */
    private val _done = Channel<Int>(Channel.BUFFERED)
    val done: Flow<Int> = _done.receiveAsFlow()

    /** Starts a fresh form with the user's defaults, optionally prefilled (e.g. from a share). */
    fun start(initialText: String) {
        viewModelScope.launch {
            val config = settings.schedulingConfig.first()
            _state.value = withText(
                AddDownloadsState(
                    destination = settings.destination.first(),
                    wifiOnly = config.wifiOnly,
                    wifiOnlyEverywhere = config.wifiOnly,
                ),
                initialText,
            )
        }
    }

    fun setText(text: String) = _state.update { withText(it, text) }

    fun setBatchName(name: String) = _state.update { it.copy(batchName = name, batchNameEdited = true) }

    fun setFileName(name: String) = _state.update { it.copy(fileName = name) }

    fun setDestination(destination: Destination) = _state.update { it.copy(destination = destination) }

    /** A folder picked for these downloads only; the Settings default stays as it is. */
    fun pickFolder(treeUri: String) {
        try {
            settings.keepFolderAccess(treeUri)
            _state.update { it.copy(destination = Destination.Folder(treeUri), error = null) }
        } catch (e: SecurityException) {
            _state.update { it.copy(error = "Couldn't get access to that folder") }
        }
    }

    fun setWifiOnly(value: Boolean) = _state.update { it.copy(wifiOnly = value) }

    fun submit() {
        val s = _state.value
        if (!s.canSubmit) return
        _state.update { it.copy(submitting = true, error = null) }
        viewModelScope.launch {
            val policy = if (s.wifiOnly) NetworkPolicy.UNMETERED_ONLY else NetworkPolicy.ANY
            try {
                if (s.links.size == 1) {
                    downloadManager.enqueue(
                        DownloadRequest(
                            url = s.links.single(),
                            fileName = s.fileName.takeIf { it.isNotBlank() },
                            networkPolicy = policy,
                            destination = s.destination,
                        )
                    )
                } else {
                    downloadManager.enqueueAll(
                        s.links.map { DownloadRequest(url = it, networkPolicy = policy, destination = s.destination) },
                        s.batchName.ifBlank { AddDownloadsLogic.suggestedBatchName(s.links) },
                    )
                }
                _state.update { it.copy(submitting = false) }
                _done.send(s.links.size)
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(submitting = false, error = e.message) }
            }
        }
    }

    private fun withText(state: AddDownloadsState, text: String): AddDownloadsState {
        val links = LinkExtractor.extract(text)
        return state.copy(
            text = text,
            links = links,
            batchName = if (state.batchNameEdited) state.batchName else AddDownloadsLogic.suggestedBatchName(links),
            error = null,
        )
    }
}
