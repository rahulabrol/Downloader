package com.downloader.core.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.downloader.core.download.DownloadManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/** Handles the buttons on download notifications. Not exported: only our PendingIntents reach it. */
@AndroidEntryPoint
class DownloadActionReceiver : BroadcastReceiver() {

    @Inject lateinit var downloadManager: DownloadManager

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1)
        val groupId = intent.getLongExtra(EXTRA_GROUP_ID, -1)
        val pending = goAsync()
        scope.launch {
            try {
                when (intent.action) {
                    PAUSE -> downloadManager.pause(id)
                    RESUME -> downloadManager.resume(id)
                    CANCEL -> downloadManager.cancel(id)
                    RETRY -> downloadManager.retry(id)
                    PAUSE_GROUP -> downloadManager.pauseGroup(groupId)
                    RESUME_GROUP -> downloadManager.resumeGroup(groupId)
                    CANCEL_GROUP -> downloadManager.cancelGroup(groupId)
                    RETRY_GROUP -> downloadManager.retryGroup(groupId)
                }
            } catch (e: Exception) {
                Timber.e(e, "Notification action %s failed", intent.action)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        const val EXTRA_ID = "download_id"
        const val EXTRA_GROUP_ID = "group_id"

        const val PAUSE = "com.downloader.action.PAUSE"
        const val RESUME = "com.downloader.action.RESUME"
        const val CANCEL = "com.downloader.action.CANCEL"
        const val RETRY = "com.downloader.action.RETRY"
        const val PAUSE_GROUP = "com.downloader.action.PAUSE_GROUP"
        const val RESUME_GROUP = "com.downloader.action.RESUME_GROUP"
        const val CANCEL_GROUP = "com.downloader.action.CANCEL_GROUP"
        const val RETRY_GROUP = "com.downloader.action.RETRY_GROUP"
    }
}
