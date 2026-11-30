package com.downloader

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.DownloadScheduler
import com.downloader.core.download.NetworkMonitor
import com.downloader.core.notification.NotificationCoordinator
import com.downloader.core.settings.SettingsRepository
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Created by Rahul Abrol on 4/9/20.
 */
@HiltAndroidApp
class DownloaderApp :
    Application(),
    Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var downloadManager: DownloadManager

    @Inject lateinit var scheduler: DownloadScheduler

    @Inject lateinit var settings: SettingsRepository

    @Inject lateinit var networkMonitor: NetworkMonitor

    @Inject lateinit var notificationCoordinator: NotificationCoordinator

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
            runCatching { notificationCoordinator.run() }.onFailure { Timber.e(it, "Notifications stopped") }
        }
        appScope.launch {
            runCatching { downloadManager.reconcile() }
                .onFailure { Timber.e(it, "Could not reschedule queued downloads") }
            // Re-run the scheduler whenever its rules change: downloads at once, Wi-Fi only,
            // battery setting, or switching between Wi-Fi and mobile data.
            combine(settings.schedulingConfig, networkMonitor.unmeteredChanges) { _, _ -> }
                .collect {
                    runCatching { scheduler.dispatch() }.onFailure { Timber.e(it, "Scheduler failed") }
                }
        }
    }
}
