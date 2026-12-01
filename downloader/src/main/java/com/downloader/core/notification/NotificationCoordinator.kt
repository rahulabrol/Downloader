package com.downloader.core.notification

import com.downloader.core.download.DownloadManager
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadStatus
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Turns changes in Room into status notifications, the same way the screens get their state.
 * Runs for the life of the app process (started from DownloaderApp), which includes every time a
 * worker runs. The running-download notification itself is posted by DownloadWorker.
 */
internal class NotificationCoordinator(private val downloadManager: DownloadManager, private val notifications: DownloadNotifications) {
    suspend fun run() = coroutineScope {
        notifications.ensureChannels()
        launch {
            val transitions = DownloadTransitions()
            downloadManager.observeAll().collect { downloads ->
                transitions.update(downloads).forEach { event ->
                    safely(event) {
                        when (event) {
                            is DownloadTransitions.Event.Paused -> notifications.showPaused(event.download)
                            is DownloadTransitions.Event.Completed -> notifications.showCompleted(event.download)
                            is DownloadTransitions.Event.Failed -> notifications.showFailed(event.download)
                            is DownloadTransitions.Event.Clear -> notifications.clearStatus(event.downloadId)
                        }
                    }
                }
            }
        }
        launch {
            val transitions = BatchTransitions()
            downloadManager.observeGroups().collect { groups ->
                transitions.update(groups).forEach { event ->
                    safely(event) {
                        when (event) {
                            is BatchTransitions.Event.Progress -> notifications.showBatchProgress(event.group)
                            is BatchTransitions.Event.Finished -> notifications.showBatchFinished(event.group)
                            is BatchTransitions.Event.Clear -> notifications.clearBatch(event.groupId)
                        }
                    }
                }
            }
        }
    }

    /** One notification that cannot be built or posted must not stop all the others. */
    private inline fun safely(event: Any, block: () -> Unit) {
        try {
            block()
        } catch (e: RuntimeException) {
            Timber.e(e, "Could not show notification for %s", event)
        }
    }
}

/**
 * Which status notifications single downloads need, from one snapshot to the next.
 * Downloads in a batch are left to [BatchTransitions]. The first snapshot only records state, so
 * reopening the app does not re-announce old results.
 */
internal class DownloadTransitions {

    sealed interface Event {
        data class Paused(val download: Download) : Event
        data class Completed(val download: Download) : Event
        data class Failed(val download: Download) : Event
        data class Clear(val downloadId: Long) : Event
    }

    private val lastStatus = mutableMapOf<Long, DownloadStatus>()
    private var primed = false

    fun update(downloads: List<Download>): List<Event> {
        val events = mutableListOf<Event>()
        for (download in downloads) {
            val previous = lastStatus.put(download.id, download.status)
            if (!primed || download.groupId != null || previous == download.status) continue
            when (download.status) {
                DownloadStatus.PAUSED -> events += Event.Paused(download)

                DownloadStatus.COMPLETED -> events += Event.Completed(download)

                DownloadStatus.FAILED -> events += Event.Failed(download)

                DownloadStatus.CANCELLED -> events += Event.Clear(download.id)

                DownloadStatus.QUEUED, DownloadStatus.RUNNING ->
                    // Resumed or retried: the paused/failed notice is out of date.
                    if (previous == DownloadStatus.PAUSED || previous == DownloadStatus.FAILED) events += Event.Clear(download.id)
            }
        }
        // Removed from the list: drop any notice still showing for it.
        val present = downloads.mapTo(HashSet()) { it.id }
        val removed = lastStatus.keys.filter { it !in present }
        removed.forEach { lastStatus.remove(it) }
        if (primed) removed.forEach { events += Event.Clear(it) }
        primed = true
        return events
    }
}

/**
 * Batch notifications: a progress summary while the batch has unfinished files, then one "done"
 * notice. Progress is only re-posted when what it shows changes, because Android drops updates
 * that come faster than a few per second.
 */
internal class BatchTransitions {

    sealed interface Event {
        data class Progress(val group: DownloadGroup) : Event
        data class Finished(val group: DownloadGroup) : Event
        data class Clear(val groupId: Long) : Event
    }

    private data class Shown(val completed: Int, val total: Int, val paused: Boolean, val percent: Int)

    private val unfinished = mutableMapOf<Long, Shown>()

    fun update(groups: List<DownloadGroup>): List<Event> {
        val events = mutableListOf<Event>()
        for (group in groups) {
            if (group.activeFiles + group.pausedFiles > 0) {
                val shown = Shown(
                    completed = group.completedFiles,
                    total = group.totalFiles,
                    paused = group.activeFiles == 0,
                    percent = (group.progress * 100).toInt(),
                )
                if (unfinished.put(group.id, shown) != shown) events += Event.Progress(group)
            } else if (unfinished.remove(group.id) != null) {
                // Every file was cancelled: nothing to announce.
                events += if (group.totalFiles == 0) Event.Clear(group.id) else Event.Finished(group)
            }
        }
        return events
    }
}
