package com.downloader.core.download

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.downloader.core.Downloader
import com.downloader.core.DownloaderGraph
import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloadEntity
import com.downloader.core.notification.DownloadNotifications
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Runs one download: Room row → HttpDownloader → FileStore → Room row.
 * Progress only ever reaches the UI through Room (see docs/downloader-blueprint.html, section 1).
 */
internal class DownloadWorker(
    context: Context,
    params: WorkerParameters,
    private val dao: DownloadDao,
    private val downloader: HttpDownloader,
    private val fileStore: FileStore,
    private val notifications: DownloadNotifications,
    private val locks: DownloadLocks,
    private val scheduler: DownloadScheduler,
) : CoroutineWorker(context, params) {

    /**
     * The constructor WorkManager calls. It works with the default worker factory and with any
     * factory an app installs (e.g. Hilt's, which falls back to this for workers it doesn't know).
     */
    constructor(context: Context, params: WorkerParameters) : this(context, params, Downloader.graph(context))

    private constructor(context: Context, params: WorkerParameters, graph: DownloaderGraph) : this(
        context,
        params,
        graph.dao,
        graph.httpDownloader,
        graph.fileStore,
        graph.notifications,
        graph.locks,
        graph.scheduler,
    )

    private val downloadId = inputData.getLong(KEY_DOWNLOAD_ID, -1)
    private var lastForegroundUpdate = 0L
    private val rate = TransferRateMeter()

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val entity = dao.getById(downloadId)
        return notifications.foregroundInfo(downloadId, displayName(entity), entity?.downloadedBytes ?: 0, -1)
    }

    // The lock makes a resumed worker wait until a just-stopped worker for the same row has unwound,
    // so two workers never write the same .part file.
    override suspend fun doWork(): Result = try {
        locks.of(downloadId).withLock { run() }
    } finally {
        // This download may have freed its slot (finished, failed, paused): start the next one.
        withContext(NonCancellable) { scheduler.dispatch() }
    }

    private suspend fun run(): Result {
        val partFile = fileStore.partFileFor(downloadId)
        // Paused, cancelled or finished while this work was waiting: nothing to do.
        if (dao.markRunning(downloadId, partFile.path, now()) == 0) return Result.success()
        val entity = dao.getById(downloadId) ?: return Result.failure()

        var title = displayName(entity)
        updateForeground(title, entity.downloadedBytes, entity.totalBytes, force = true)

        return try {
            val result = downloader.download(
                HttpDownloader.Spec(
                    url = entity.url,
                    partFile = partFile,
                    headers = entity.headers,
                    etag = entity.etag,
                    lastModified = entity.lastModified,
                ),
                onStart = { info ->
                    val name = FileNameResolver.resolve(
                        url = info.finalUrl,
                        contentDisposition = info.contentDisposition,
                        mimeType = info.mimeType,
                        requestedName = entity.requestedFileName,
                    )
                    val mime = MimeTypes.resolve(info.mimeType, name)
                    title = name
                    dao.updateMetadata(
                        id = downloadId,
                        fileName = name,
                        mimeType = mime,
                        category = MimeTypes.categoryFor(mime),
                        totalBytes = info.totalBytes,
                        etag = info.etag,
                        lastModified = info.lastModified,
                        now = now(),
                    )
                    // After the metadata write, so a failed check still shows the file's size.
                    ensureEnoughSpace(entity, info)
                },
                onProgress = { downloaded, total ->
                    rate.update(downloaded, System.nanoTime())
                    dao.updateProgress(downloadId, downloaded, total, now(), rate.bytesPerSecond)
                    setProgress(workDataOf(KEY_DOWNLOADED to downloaded, KEY_TOTAL to total))
                    updateForeground(title, downloaded, total)
                },
            )

            val current = dao.getById(downloadId) ?: return Result.failure()
            val fileName = current.fileName
                ?: FileNameResolver.resolve(entity.url, mimeType = current.mimeType, requestedName = entity.requestedFileName)
            val saved = fileStore.save(partFile, fileName, current.mimeType, current.category, current.destination)
            if (dao.markCompleted(downloadId, saved.uri, saved.fileName, result.bytesOnDisk, now()) == 0) {
                // Cancelled while the file was being saved: honour the cancel.
                fileStore.delete(saved.uri)
            }
            Result.success()
        } catch (e: CancellationException) {
            // Stopped by WorkManager. A user pause/cancel already changed the status; if the system
            // stopped us (constraints, quota), put the row back in the queue for the rescheduled run.
            withContext(NonCancellable) { dao.requeueIfRunning(downloadId, now()) }
            throw e
        } catch (e: DownloadException) {
            Timber.w(e, "Download %d failed (retryable=%s, attempt=%d)", downloadId, e.retryable, runAttemptCount)
            if (e.retryable && runAttemptCount < MAX_ATTEMPTS - 1) {
                dao.markRetrying(downloadId, e.message, now())
                Result.retry()
            } else {
                dao.markFailed(downloadId, e.message, now())
                if (e is DownloadException.Http) {
                    // The URL itself is bad (404, 403…): partial bytes are useless.
                    partFile.delete()
                    dao.clearPartial(downloadId)
                }
                Result.failure()
            }
        } catch (e: IOException) {
            Timber.e(e, "Download %d failed writing to storage", downloadId)
            dao.markFailed(downloadId, e.message ?: "Could not save the file", now())
            Result.failure()
        }
    }

    /**
     * Fails fast, before any bytes arrive, when the file cannot fit. At the peak of a save that
     * copies (shared storage, a picked folder) the `.part` file and the copy exist together.
     */
    private fun ensureEnoughSpace(entity: DownloadEntity, info: HttpDownloader.ResponseInfo) {
        val total = info.totalBytes
        if (total <= 0) return
        val stillToDownload = total - info.resumedFrom
        val copy = if (fileStore.copiesOnSave(entity.destination)) total else 0L
        val needed = stillToDownload + copy + SPACE_MARGIN_BYTES
        val available = fileStore.availableBytes()
        if (available < needed) {
            throw DownloadException.DiskFull(
                "Not enough storage: needs ${DownloadText.formatBytes(needed)}, " +
                    "${DownloadText.formatBytes(available)} free",
            )
        }
    }

    private suspend fun updateForeground(title: String, downloaded: Long, total: Long, force: Boolean = false) {
        val now = System.currentTimeMillis()
        // Android drops notification updates that come faster than a few per second.
        if (!force && now - lastForegroundUpdate < FOREGROUND_UPDATE_INTERVAL_MS) return
        lastForegroundUpdate = now
        try {
            setForeground(
                notifications.foregroundInfo(
                    id = downloadId,
                    title = title,
                    downloaded = downloaded,
                    total = total,
                    bytesPerSecond = rate.bytesPerSecond,
                    secondsLeft = rate.secondsLeft(downloaded, total),
                ),
            )
        } catch (e: IllegalStateException) {
            // Android 12+ refuses to start a foreground service from the background in some cases.
            // The download still runs as normal background work.
            Timber.w(e, "Could not promote download %d to foreground", downloadId)
        }
    }

    private fun displayName(entity: DownloadEntity?): String = entity?.fileName ?: entity?.requestedFileName
        ?: entity?.url?.let { FileNameResolver.fileNameFromUrl(it) } ?: "Download"

    private fun now() = System.currentTimeMillis()

    companion object {
        const val KEY_DOWNLOAD_ID = "download_id"
        const val KEY_DOWNLOADED = "downloaded"
        const val KEY_TOTAL = "total"
        const val MAX_ATTEMPTS = 5
        private const val FOREGROUND_UPDATE_INTERVAL_MS = 1_000L

        /** Headroom so a download never fills the device to the last byte. */
        private const val SPACE_MARGIN_BYTES = 50L * 1024 * 1024
    }
}
