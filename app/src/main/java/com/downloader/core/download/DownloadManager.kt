package com.downloader.core.download

import androidx.room.withTransaction
import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloadEntity
import com.downloader.core.database.DownloadGroupEntity
import com.downloader.core.database.DownloaderDatabase
import com.downloader.core.database.toDownload
import com.downloader.core.database.toGroup
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadRequest
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.toSaveLocation
import com.downloader.core.settings.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The one entry point the UI, share targets and notification actions use. */
interface DownloadManager {
    /** Queues one download and returns its id. Throws [IllegalArgumentException] for a non-http(s) URL. */
    suspend fun enqueue(request: DownloadRequest): Long

    /**
     * Queues several downloads as one batch and returns the batch id. All URLs are checked first;
     * if any is invalid nothing is queued and [IllegalArgumentException] names the bad ones.
     */
    suspend fun enqueueAll(requests: List<DownloadRequest>, groupName: String): Long

    suspend fun pause(id: Long)
    suspend fun resume(id: Long)
    suspend fun retry(id: Long)

    /** Stops the download and deletes its partial bytes. */
    suspend fun cancel(id: Long)

    suspend fun pauseGroup(groupId: Long)
    suspend fun resumeGroup(groupId: Long)

    /** Retries the batch's failed files. */
    suspend fun retryGroup(groupId: Long)
    suspend fun cancelGroup(groupId: Long)

    /**
     * Removes downloads from the list, cancelling any that are still active. With [deleteFiles]
     * their saved files are deleted too; otherwise the files stay where they are.
     */
    suspend fun remove(ids: List<Long>, deleteFiles: Boolean = false)

    fun observe(id: Long): Flow<Download?>
    fun observeAll(): Flow<List<Download>>
    fun observeGroup(groupId: Long): Flow<DownloadGroup?>
    fun observeGroups(): Flow<List<DownloadGroup>>

    /** Makes sure queued downloads have work scheduled; safe to call on every app start. */
    suspend fun reconcile()
}

@Singleton
class DownloadManagerImpl @Inject constructor(
    private val database: DownloaderDatabase,
    private val dao: DownloadDao,
    private val work: WorkScheduler,
    private val scheduler: DownloadScheduler,
    private val fileStore: FileStore,
    private val locks: DownloadLocks,
    private val settings: SettingsRepository,
) : DownloadManager {

    override suspend fun enqueue(request: DownloadRequest): Long {
        val url = validUrlOrNull(request.url)
        require(url != null) { "Not a valid http(s) link: ${request.url.trim()}" }
        val id = dao.insert(newRow(request.copy(url = url), groupId = null, defaultDestination()))
        scheduler.dispatch()
        return id
    }

    override suspend fun enqueueAll(requests: List<DownloadRequest>, groupName: String): Long {
        require(requests.isNotEmpty()) { "Nothing to download" }
        val invalid = requests.filter { validUrlOrNull(it.url) == null }
        require(invalid.isEmpty()) {
            "Not valid http(s) links: ${invalid.joinToString(limit = 3) { it.url.trim() }}"
        }
        val destination = defaultDestination()
        val groupId = database.withTransaction {
            val groupId = dao.insertGroup(DownloadGroupEntity(name = groupName, createdAt = now()))
            dao.insertAll(requests.map { newRow(it.copy(url = validUrlOrNull(it.url)!!), groupId, destination) })
            groupId
        }
        scheduler.dispatch()
        return groupId
    }

    override suspend fun pause(id: Long) {
        if (dao.transition(id, ACTIVE, DownloadStatus.PAUSED, now()) > 0) {
            work.cancel(id)
            scheduler.dispatch()
        }
    }

    override suspend fun resume(id: Long) {
        if (dao.transition(id, listOf(DownloadStatus.PAUSED), DownloadStatus.QUEUED, now()) > 0) scheduler.dispatch()
    }

    override suspend fun retry(id: Long) {
        if (dao.resetForRetry(id, now()) > 0) scheduler.dispatch()
    }

    override suspend fun cancel(id: Long) {
        if (dao.transition(id, CANCELLABLE, DownloadStatus.CANCELLED, now()) == 0) return
        work.cancel(id)
        scheduler.dispatch()
        deletePartial(id)
    }

    override suspend fun pauseGroup(groupId: Long) {
        val ids = dao.idsInGroup(groupId, ACTIVE)
        dao.transitionGroup(groupId, ACTIVE, DownloadStatus.PAUSED, now())
        ids.forEach(work::cancel)
        scheduler.dispatch()
    }

    override suspend fun resumeGroup(groupId: Long) {
        if (dao.transitionGroup(groupId, listOf(DownloadStatus.PAUSED), DownloadStatus.QUEUED, now()) > 0) {
            scheduler.dispatch()
        }
    }

    override suspend fun retryGroup(groupId: Long) {
        if (dao.retryFailedInGroup(groupId, now()) > 0) scheduler.dispatch()
    }

    override suspend fun cancelGroup(groupId: Long) {
        val ids = dao.idsInGroup(groupId, CANCELLABLE)
        dao.transitionGroup(groupId, CANCELLABLE, DownloadStatus.CANCELLED, now())
        ids.forEach(work::cancel)
        scheduler.dispatch()
        ids.forEach { deletePartial(it) }
    }

    override suspend fun remove(ids: List<Long>, deleteFiles: Boolean) {
        if (ids.isEmpty()) return
        ids.forEach { cancel(it) } // no-op for finished ones
        if (deleteFiles) {
            dao.getByIds(ids).mapNotNull { it.destinationUri }.forEach { fileStore.delete(it) }
        }
        database.withTransaction {
            dao.delete(ids)
            dao.deleteEmptyGroups()
        }
    }

    override fun observe(id: Long): Flow<Download?> = dao.observeById(id).map { it?.toDownload() }

    override fun observeAll(): Flow<List<Download>> = dao.observeAll().map { rows -> rows.map { it.toDownload() } }

    override fun observeGroup(groupId: Long): Flow<DownloadGroup?> = dao.observeGroup(groupId).map { it?.toGroup() }

    override fun observeGroups(): Flow<List<DownloadGroup>> = dao.observeGroups().map { rows -> rows.map { it.toGroup() } }

    override suspend fun reconcile() = scheduler.reschedule()

    /** Waits for a running worker to unwind before deleting the file it was writing. */
    private suspend fun deletePartial(id: Long) {
        locks.of(id).withLock {
            fileStore.partFileFor(id).delete()
            dao.clearPartial(id)
        }
    }

    private suspend fun defaultDestination(): Destination = settings.destination.first()

    private fun newRow(request: DownloadRequest, groupId: Long?, defaultDestination: Destination): DownloadEntity {
        // The destination is fixed at enqueue time, so changing the setting later
        // does not move downloads that are already queued.
        val (saveLocation, folderUri) = (request.destination ?: defaultDestination).toSaveLocation()
        val now = now()
        return DownloadEntity(
            groupId = groupId,
            url = request.url,
            requestedFileName = request.fileName?.let(FileNameResolver::sanitize)?.takeIf { it.isNotEmpty() },
            headers = request.headers,
            networkPolicy = request.networkPolicy,
            priority = request.priority,
            saveLocation = saveLocation,
            folderUri = folderUri,
            createdAt = now,
            updatedAt = now,
        )
    }

    private fun validUrlOrNull(url: String): String? = url.trim().takeIf { it.toHttpUrlOrNull() != null }

    private fun now() = System.currentTimeMillis()

    private companion object {
        val ACTIVE = listOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING)
        val CANCELLABLE = listOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED, DownloadStatus.FAILED)
    }
}
