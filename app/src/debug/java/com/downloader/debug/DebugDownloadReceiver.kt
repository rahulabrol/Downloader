package com.downloader.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.DownloadRequest
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Debug-only hook for testing downloads from the command line:
 *
 *   adb shell am broadcast -a com.downloader.debug.ENQUEUE --es url https://example.org/big.zip
 *       optional: --es dest bytype|downloads|app   (default: the Save to setting)
 *   adb shell am broadcast -a com.downloader.debug.PAUSE --el id 3   (also RESUME, CANCEL)
 *   adb shell am broadcast -a com.downloader.debug.ENQUEUE_BATCH --es urls "https://a,https://b" --es name Trip
 *   adb shell am broadcast -a com.downloader.debug.PAUSE_GROUP --el group 1   (also RESUME_GROUP, CANCEL_GROUP)
 */
@AndroidEntryPoint
class DebugDownloadReceiver : BroadcastReceiver() {

    @Inject lateinit var downloadManager: DownloadManager

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val id = intent.getLongExtra("id", -1)
                when (intent.action) {
                    "com.downloader.debug.ENQUEUE" -> {
                        val url = intent.getStringExtra("url") ?: return@launch
                        val destination = when (intent.getStringExtra("dest")) {
                            "bytype" -> Destination.ByFileType
                            "downloads" -> Destination.Downloads
                            "app" -> Destination.AppStorage
                            else -> null
                        }
                        val id = downloadManager.enqueue(DownloadRequest(url, destination = destination))
                        Timber.i("Debug enqueue %s → id %d", url, id)
                    }

                    "com.downloader.debug.ENQUEUE_BATCH" -> {
                        val urls = intent.getStringExtra("urls")?.split(',')?.filter { it.isNotBlank() } ?: return@launch
                        val name = intent.getStringExtra("name") ?: "Batch"
                        val groupId = downloadManager.enqueueAll(urls.map { DownloadRequest(it) }, name)
                        Timber.i("Debug batch of %d → group %d", urls.size, groupId)
                    }

                    "com.downloader.debug.PAUSE_GROUP" -> downloadManager.pauseGroup(intent.getLongExtra("group", -1))

                    "com.downloader.debug.RESUME_GROUP" -> downloadManager.resumeGroup(intent.getLongExtra("group", -1))

                    "com.downloader.debug.CANCEL_GROUP" -> downloadManager.cancelGroup(intent.getLongExtra("group", -1))

                    "com.downloader.debug.PAUSE" -> downloadManager.pause(id)

                    "com.downloader.debug.RESUME" -> downloadManager.resume(id)

                    "com.downloader.debug.CANCEL" -> downloadManager.cancel(id)
                }
            } catch (e: Exception) {
                Timber.e(e, "Debug download command failed")
            } finally {
                pending.finish()
            }
        }
    }
}
