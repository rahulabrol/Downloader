package com.downloader

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.downloader.core.download.DownloadManager
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Created by Rahul Abrol on 4/9/20.
 */
@HiltAndroidApp
class DownloaderApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var downloadManager: DownloadManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // WorkManager is initialised on demand with this config (its default initializer is removed
    // in the manifest), so workers get their dependencies from Hilt.
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) android.util.Log.INFO else android.util.Log.ERROR)
            .build()

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            runCatching { downloadManager.reconcile() }
                .onFailure { Timber.e(it, "Could not reschedule queued downloads") }
        }
    }
}
