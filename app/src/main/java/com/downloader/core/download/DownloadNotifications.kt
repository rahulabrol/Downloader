package com.downloader.core.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import com.downloader.R
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The progress notification a running download needs to stay in the foreground.
 * Kept deliberately small; Phase 4 adds actions, batch summaries and completion notices.
 */
@Singleton
class DownloadNotifications @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_PROGRESS,
                context.getString(R.string.notification_channel_downloads),
                NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(channel)
        }
    }

    fun foregroundInfo(id: Long, title: String, downloaded: Long, total: Long): ForegroundInfo {
        val notification = progressNotification(title, downloaded, total)
        val notificationId = notificationIdFor(id)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun progressNotification(title: String, downloaded: Long, total: Long): Notification {
        ensureChannel()
        val indeterminate = total <= 0
        val percent = if (indeterminate) 0 else ((downloaded * 100) / total).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(title)
            .setContentText(
                if (indeterminate) formatBytes(downloaded)
                else "$percent% · ${formatBytes(downloaded)} of ${formatBytes(total)}"
            )
            .setProgress(100, percent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .build()
    }

    companion object {
        const val CHANNEL_PROGRESS = "downloads_progress"
        private const val NOTIFICATION_ID_BASE = 10_000

        fun notificationIdFor(downloadId: Long): Int = NOTIFICATION_ID_BASE + (downloadId % 1_000_000).toInt()

        fun formatBytes(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val units = listOf("KB", "MB", "GB", "TB")
            var value = bytes / 1024.0
            var unit = 0
            while (value >= 1024 && unit < units.lastIndex) {
                value /= 1024
                unit++
            }
            return if (value >= 100) "%.0f %s".format(value, units[unit]) else "%.1f %s".format(value, units[unit])
        }
    }
}
