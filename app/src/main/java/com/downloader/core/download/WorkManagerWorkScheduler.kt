package com.downloader.core.download

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** One unique WorkManager job per download, named "download-<id>". */
@Singleton
class WorkManagerWorkScheduler @Inject constructor(
    private val workManager: WorkManager,
) : WorkScheduler {

    override fun schedule(downloadId: Long, unmeteredOnly: Boolean, batteryNotLow: Boolean, replace: Boolean) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_DOWNLOAD_ID to downloadId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(if (unmeteredOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(batteryNotLow)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            // Start right away when quota allows; otherwise run as normal work rather than fail.
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(WORK_TAG)
            .build()
        // KEEP: if work for this id is already queued or running, leave it alone.
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        workManager.enqueueUniqueWork(workName(downloadId), policy, request)
    }

    override fun cancel(downloadId: Long) {
        workManager.cancelUniqueWork(workName(downloadId))
    }

    companion object {
        const val WORK_TAG = "download"
        private const val BACKOFF_SECONDS = 10L
        fun workName(id: Long) = "download-$id"
    }
}
