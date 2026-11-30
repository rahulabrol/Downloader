package com.downloader.core.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import androidx.work.ForegroundInfo
import com.downloader.R
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadGroup
import com.downloader.ui.main.view.DownloadActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Builds and posts every notification the app shows.
 *
 * Notification ids live in separate ranges: running download (owned by WorkManager's foreground
 * service), download status (paused/done/failed), batch progress, batch finished.
 */
@Singleton
class DownloadNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val manager = NotificationManagerCompat.from(context)

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannels(
            listOf(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    context.getString(R.string.notification_channel_downloads),
                    NotificationManager.IMPORTANCE_LOW,
                ),
                NotificationChannel(
                    CHANNEL_FINISHED,
                    context.getString(R.string.notification_channel_finished),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        )
    }

    // --- Running download (foreground) ---

    fun foregroundInfo(
        id: Long,
        title: String,
        downloaded: Long,
        total: Long,
        bytesPerSecond: Double? = null,
        secondsLeft: Long? = null,
    ): ForegroundInfo {
        ensureChannels()
        val indeterminate = total <= 0
        val notification = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(NotificationText.progress(downloaded, total, bytesPerSecond, secondsLeft))
            .setProgress(100, NotificationText.percent(downloaded, total), indeterminate)
            .setContentIntent(openApp())
            .addAction(0, context.getString(R.string.action_pause), action(DownloadActionReceiver.PAUSE, id))
            .addAction(0, context.getString(R.string.action_cancel), action(DownloadActionReceiver.CANCEL, id))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
        val notificationId = runningId(id)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    // --- Single download status ---

    fun showPaused(download: Download) {
        val total = download.totalBytes
        notify(
            statusId(download.id),
            NotificationCompat.Builder(context, CHANNEL_PROGRESS)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(displayName(download))
                .setContentText(
                    context.getString(R.string.notification_paused, NotificationText.progress(download.downloadedBytes, total, null, null))
                )
                .setProgress(100, NotificationText.percent(download.downloadedBytes, total), false)
                .setContentIntent(openApp())
                .addAction(0, context.getString(R.string.action_resume), action(DownloadActionReceiver.RESUME, download.id))
                .addAction(0, context.getString(R.string.action_cancel), action(DownloadActionReceiver.CANCEL, download.id))
                .setSilent(true)
                .build(),
        )
    }

    fun showCompleted(download: Download) {
        notify(
            statusId(download.id),
            NotificationCompat.Builder(context, CHANNEL_FINISHED)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(displayName(download))
                .setContentText(context.getString(R.string.notification_completed, NotificationText.formatBytes(download.totalBytes)))
                .setContentIntent(download.destinationUri?.let { openFile(download.id, it, download.mimeType) } ?: openApp())
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build(),
        )
    }

    fun showFailed(download: Download) {
        notify(
            statusId(download.id),
            NotificationCompat.Builder(context, CHANNEL_FINISHED)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(context.getString(R.string.notification_failed_title, displayName(download)))
                .setContentText(download.errorMessage ?: context.getString(R.string.notification_failed_unknown))
                .setContentIntent(openApp())
                .addAction(0, context.getString(R.string.action_retry), action(DownloadActionReceiver.RETRY, download.id))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .build(),
        )
    }

    fun clearStatus(downloadId: Long) = manager.cancel(statusId(downloadId))

    // --- Batches ---

    /**
     * Ongoing batch notification while it has queued, running or paused files. Deliberately not a
     * group summary: Android shows a summary with children only as a header, hiding its text and
     * its Pause all / Cancel buttons.
     */
    fun showBatchProgress(group: DownloadGroup) {
        val paused = group.activeFiles == 0 && group.pausedFiles > 0
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(group.name)
            .setContentText(
                context.getString(
                    if (paused) R.string.notification_batch_paused else R.string.notification_batch_progress,
                    group.completedFiles, group.totalFiles,
                )
            )
            .setProgress(100, (group.progress * 100).toInt(), false)
            .setContentIntent(openApp())
            .setOngoing(!paused)
            .setOnlyAlertOnce(true)
            .setSilent(true)
        if (paused) {
            builder.addAction(0, context.getString(R.string.action_resume_all), groupAction(DownloadActionReceiver.RESUME_GROUP, group.id))
        } else {
            builder.addAction(0, context.getString(R.string.action_pause_all), groupAction(DownloadActionReceiver.PAUSE_GROUP, group.id))
        }
        builder.addAction(0, context.getString(R.string.action_cancel), groupAction(DownloadActionReceiver.CANCEL_GROUP, group.id))
        notify(batchProgressId(group.id), builder.build())
    }

    /** One notice when a batch is done, instead of one per file. */
    fun showBatchFinished(group: DownloadGroup) {
        manager.cancel(batchProgressId(group.id))
        val text = if (group.failedFiles > 0) {
            context.getString(R.string.notification_batch_done_with_failures, group.completedFiles, group.totalFiles, group.failedFiles)
        } else {
            context.getString(R.string.notification_batch_done, group.completedFiles)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_FINISHED)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(group.name)
            .setContentText(text)
            .setContentIntent(openApp())
            .setAutoCancel(true)
        if (group.failedFiles > 0) {
            builder.addAction(0, context.getString(R.string.action_retry_failed), groupAction(DownloadActionReceiver.RETRY_GROUP, group.id))
        }
        notify(batchFinishedId(group.id), builder.build())
    }

    fun clearBatch(groupId: Long) {
        manager.cancel(batchProgressId(groupId))
        manager.cancel(batchFinishedId(groupId))
    }

    // --- Helpers ---

    private fun notify(id: Int, notification: Notification) {
        // Without permission (Android 13+, denied) posting is a silent no-op; check to avoid a SecurityException.
        if (!manager.areNotificationsEnabled()) return
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            Timber.w(e, "Notification permission missing")
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, DownloadActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Opens the saved file in whatever app handles its type. */
    private fun openFile(downloadId: Long, uriString: String, mimeType: String?): PendingIntent {
        val uri = Uri.parse(uriString).let { uri ->
            if (uri.scheme == "file") {
                // App-storage files are shared through our FileProvider; file:// URIs can't leave the app.
                FileProvider.getUriForFile(context, "${context.packageName}.files", File(uri.path!!))
            } else {
                uri
            }
        }
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mimeType ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            context,
            requestCode("open", downloadId),
            view,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun action(action: String, downloadId: Long) = broadcast(action, downloadId, DownloadActionReceiver.EXTRA_ID)

    private fun groupAction(action: String, groupId: Long) = broadcast(action, groupId, DownloadActionReceiver.EXTRA_GROUP_ID)

    private fun broadcast(action: String, id: Long, extra: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        requestCode(action, id),
        Intent(context, DownloadActionReceiver::class.java).setAction(action).putExtra(extra, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun displayName(download: Download) =
        download.fileName ?: download.url.substringAfterLast('/').ifBlank { context.getString(R.string.app_name) }

    companion object {
        const val CHANNEL_PROGRESS = "downloads_progress"
        const val CHANNEL_FINISHED = "downloads_finished"

        private const val ID_RANGE = 10_000_000

        fun runningId(downloadId: Long) = 1 * ID_RANGE + (downloadId % ID_RANGE).toInt()
        fun statusId(downloadId: Long) = 2 * ID_RANGE + (downloadId % ID_RANGE).toInt()
        fun batchProgressId(groupId: Long) = 3 * ID_RANGE + (groupId % ID_RANGE).toInt()
        fun batchFinishedId(groupId: Long) = 4 * ID_RANGE + (groupId % ID_RANGE).toInt()

        /** Distinct per action and id, so one PendingIntent never replaces another's extras. */
        private fun requestCode(action: String, id: Long) = 31 * action.hashCode() + id.hashCode()
    }
}
