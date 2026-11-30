package com.downloader.core.download

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloadEntity
import com.downloader.core.database.toDownload
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.NetworkPolicy
import com.downloader.core.download.model.DownloadRequest
import com.downloader.core.download.model.toSaveLocation
import com.downloader.core.settings.SettingsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** The one entry point the UI, share targets and notification actions use. */
interface DownloadManager {
    /** Queues [request] and returns its id. Throws [IllegalArgumentException] for non-http(s) URLs. */
    suspend fun enqueue(request: DownloadRequest): Long

    suspend fun pause(id: Long)
    suspend fun resume(id: Long)
    suspend fun retry(id: Long)

    /** Stops the download and deletes its partial bytes. */
    suspend fun cancel(id: Long)

    fun observe(id: Long): Flow<Download?>
    fun observeAll(): Flow<List<Download>>

    /** Makes sure every queued or running row has work scheduled; safe to call on every app start. */
    suspend fun reconcile()
}

@Singleton
class DownloadManagerImpl @Inject constructor(
    private val dao: DownloadDao,
    private val workManager: WorkManager,
    private val fileStore: FileStore,
    private val locks: DownloadLocks,
    private val settings: SettingsRepository,
) : DownloadManager {

    override suspend fun enqueue(request: DownloadRequest): Long {
        val url = request.url.trim()
        require(url.toHttpUrlOrNull() != null) { "Not a valid http(s) link: $url" }
        // The destination is fixed at enqueue time, so changing the setting later
        // does not move downloads that are already queued.
        val (saveLocation, folderUri) = (request.destination ?: settings.destination.first()).toSaveLocation()
        val now = System.currentTimeMillis()
        val id = dao.insert(
            DownloadEntity(
                url = url,
                requestedFileName = request.fileName?.let(FileNameResolver::sanitize)?.takeIf { it.isNotEmpty() },
                headers = request.headers,
                networkPolicy = request.networkPolicy,
                priority = request.priority,
                saveLocation = saveLocation,
                folderUri = folderUri,
                createdAt = now,
                updatedAt = now,
            )
        )
        schedule(id, request.networkPolicy)
        return id
    }

    override suspend fun pause(id: Long) {
        val changed = dao.transition(id, listOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING), DownloadStatus.PAUSED, now())
        if (changed > 0) workManager.cancelUniqueWork(workName(id))
    }

    override suspend fun resume(id: Long) {
        if (dao.transition(id, listOf(DownloadStatus.PAUSED), DownloadStatus.QUEUED, now()) > 0) {
            scheduleExisting(id)
        }
    }

    override suspend fun retry(id: Long) {
        if (dao.resetForRetry(id, now()) > 0) scheduleExisting(id)
    }

    override suspend fun cancel(id: Long) {
        val from = listOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED, DownloadStatus.FAILED)
        if (dao.transition(id, from, DownloadStatus.CANCELLED, now()) == 0) return
        workManager.cancelUniqueWork(workName(id))
        // Waits for a running worker to unwind before deleting the file it was writing.
        locks.of(id).withLock {
            fileStore.partFileFor(id).delete()
            dao.clearPartial(id)
        }
    }

    override fun observe(id: Long): Flow<Download?> = dao.observeById(id).map { it?.toDownload() }

    override fun observeAll(): Flow<List<Download>> = dao.observeAll().map { rows -> rows.map { it.toDownload() } }

    override suspend fun reconcile() {
        dao.getActive().forEach { schedule(it.id, it.networkPolicy) }
    }

    private suspend fun scheduleExisting(id: Long) {
        val entity = dao.getById(id) ?: return
        schedule(id, entity.networkPolicy)
    }

    private fun schedule(id: Long, policy: NetworkPolicy) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_DOWNLOAD_ID to id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(
                        if (policy == NetworkPolicy.UNMETERED_ONLY) NetworkType.UNMETERED else NetworkType.CONNECTED
                    )
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            // Start right away when quota allows; otherwise run as normal work rather than fail.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(WORK_TAG)
            .build()
        // KEEP: if work for this id is already queued or running, leave it alone.
        workManager.enqueueUniqueWork(workName(id), ExistingWorkPolicy.KEEP, request)
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        const val WORK_TAG = "download"
        private const val BACKOFF_SECONDS = 10L
        fun workName(id: Long) = "download-$id"
    }
}
