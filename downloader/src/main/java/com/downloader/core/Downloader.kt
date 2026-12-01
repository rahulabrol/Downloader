package com.downloader.core

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.room.Room
import androidx.startup.Initializer
import androidx.work.WorkManager
import com.downloader.core.database.DownloaderDatabase
import com.downloader.core.download.AndroidFileStore
import com.downloader.core.download.DownloadLocks
import com.downloader.core.download.DownloadManager
import com.downloader.core.download.DownloadManagerImpl
import com.downloader.core.download.DownloadScheduler
import com.downloader.core.download.HttpDownloader
import com.downloader.core.download.MediaTarget
import com.downloader.core.download.NetworkMonitor
import com.downloader.core.download.SchedulingConfigSource
import com.downloader.core.download.WorkManagerWorkScheduler
import com.downloader.core.notification.DownloadNotifications
import com.downloader.core.notification.NotificationCoordinator
import com.downloader.core.settings.DownloaderSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import timber.log.Timber

/**
 * The library's entry point.
 *
 * ```
 * val id = Downloader.manager(context).enqueue(DownloadRequest("https://example.org/file.pdf"))
 * Downloader.manager(context).observe(id).collect { download -> … }
 * ```
 *
 * It starts by itself with the app process (through androidx.startup), so downloads queued in an
 * earlier run carry on without the app calling anything. Configure it with [DownloaderConfig.Provider].
 */
public object Downloader {

    // Holds only the application context, which lives as long as the process.
    @SuppressLint("StaticFieldLeak")
    @Volatile
    private var graph: DownloaderGraph? = null

    /** Queue, control and observe downloads. */
    public fun manager(context: Context): DownloadManager = graph(context).manager

    /** Default "Save to" and the rules for when downloads may run. */
    public fun settings(context: Context): DownloaderSettings = graph(context).settings

    internal fun graph(context: Context): DownloaderGraph = graph ?: synchronized(this) {
        graph ?: run {
            val app = context.applicationContext
            val config = (app as? DownloaderConfig.Provider)?.downloaderConfig ?: DownloaderConfig()
            DownloaderGraph(app, config).also {
                graph = it
                it.start()
            }
        }
    }
}

/**
 * Starts the library when the app process starts. Listed in the library's manifest; an app that
 * turns off automatic startup can list it in its own manifest, or simply call [Downloader] early.
 */
public class DownloaderInitializer : Initializer<DownloadManager> {
    override fun create(context: Context): DownloadManager = Downloader.manager(context)

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}

/** Builds every object once per process: the library's own dependency graph, with no DI framework. */
internal class DownloaderGraph(private val context: Context, config: DownloaderConfig) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val showStatusNotifications = config.notifications.showStatusNotifications

    val database: DownloaderDatabase =
        Room.databaseBuilder(context, DownloaderDatabase::class.java, DownloaderDatabase.NAME).build()
    val dao = database.downloadDao()
    val settings = DownloaderSettings(context)
    val networkMonitor = NetworkMonitor(context)
    val fileStore = AndroidFileStore(context, config.publicFolderName ?: MediaTarget.DEFAULT_FOLDER)
    val httpDownloader = HttpDownloader(config.okHttpClient ?: OkHttpClient())
    val notifications = DownloadNotifications(context, config.notifications)
    val locks = DownloadLocks()

    // WorkManager is looked up on first use, so an app that configures it on demand
    // (Configuration.Provider) has had the chance to do so.
    private val workScheduler = WorkManagerWorkScheduler { WorkManager.getInstance(context) }

    val scheduler = DownloadScheduler(
        dao = dao,
        work = workScheduler,
        config = object : SchedulingConfigSource {
            override val schedulingConfig = settings.schedulingConfig
        },
        network = networkMonitor,
    )

    val manager: DownloadManager = DownloadManagerImpl(database, dao, workScheduler, scheduler, fileStore, locks, settings)

    /**
     * Process-long work: status notifications, and keeping the queue moving. Posted to the main
     * thread so it runs after `Application.onCreate`: the initializer runs earlier, and an app may
     * configure WorkManager (e.g. with a Hilt worker factory) only once its `onCreate` has run.
     */
    fun start() {
        Handler(Looper.getMainLooper()).post(::launchBackgroundWork)
    }

    private fun launchBackgroundWork() {
        if (showStatusNotifications) {
            scope.launch {
                runCatching { NotificationCoordinator(manager, notifications).run() }
                    .onFailure { Timber.e(it, "Notifications stopped") }
            }
        }
        scope.launch {
            runCatching { scheduler.reschedule() }.onFailure { Timber.e(it, "Could not reschedule queued downloads") }
            // Re-run the scheduler whenever its rules change: downloads at once, Wi-Fi only,
            // battery setting, or switching between Wi-Fi and mobile data.
            combine(settings.schedulingConfig, networkMonitor.unmeteredChanges) { _, _ -> }
                .collect {
                    runCatching { scheduler.dispatch() }.onFailure { Timber.e(it, "Scheduler failed") }
                }
        }
    }
}
