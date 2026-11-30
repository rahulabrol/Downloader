package com.downloader.core.download

import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloadEntity
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.NetworkPolicy
import com.downloader.core.download.model.SchedulingConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Starts and stops the background work for one download. Backed by WorkManager in the app. */
interface WorkScheduler {
    /** [replace]: swap already-queued work for new work (to change its constraints). */
    fun schedule(downloadId: Long, unmeteredOnly: Boolean, batteryNotLow: Boolean, replace: Boolean = false)
    fun cancel(downloadId: Long)
}

/** The settings the scheduler obeys. Backed by DataStore in the app. */
interface SchedulingConfigSource {
    val schedulingConfig: Flow<SchedulingConfig>
}

/** Current network state. */
interface NetworkStatus {
    fun isUnmetered(): Boolean
}

/**
 * Decides which queued downloads run. Only rows it has dispatched get WorkManager work, at most
 * [SchedulingConfig.maxConcurrent] at a time. Wi-Fi-only rows are dispatched only while on an
 * unmetered network, so they never hold a slot waiting for Wi-Fi. Call [dispatch] whenever a slot
 * may have freed or the rules changed; it is idempotent.
 */
@Singleton
class DownloadScheduler @Inject constructor(
    private val dao: DownloadDao,
    private val work: WorkScheduler,
    private val config: SchedulingConfigSource,
    private val network: NetworkStatus,
) {
    private val mutex = Mutex()

    /** Constraint-relevant settings the queued work was last scheduled with. */
    private var scheduledWith: Pair<Boolean, Boolean>? = null

    suspend fun dispatch() = mutex.withLock {
        val cfg = config.schedulingConfig.first()
        val unmetered = network.isUnmetered()
        val dispatched = dao.getDispatchedActive()

        // Wi-Fi-only or battery setting changed: give queued work the new constraints.
        val constraints = cfg.wifiOnly to cfg.waitWhileBatteryLow
        if (scheduledWith != null && scheduledWith != constraints) {
            dispatched.filter { it.status == DownloadStatus.QUEUED }
                .forEach { work.schedule(it.id, needsUnmetered(it, cfg), cfg.waitWhileBatteryLow, replace = true) }
        }
        scheduledWith = constraints

        val plan = DispatchPlanner.plan(dispatched, dao.getWaiting(), cfg, unmetered)
        val now = System.currentTimeMillis()
        plan.stop.forEach { id ->
            if (dao.undispatch(id, now) > 0) work.cancel(id)
        }
        plan.start.forEach { row ->
            if (dao.markDispatched(row.id, now) > 0) {
                work.schedule(row.id, needsUnmetered(row, cfg), cfg.waitWhileBatteryLow)
            }
        }
    }

    /** On app start: make sure every dispatched row still has its work, then fill free slots. */
    suspend fun reschedule() {
        val cfg = config.schedulingConfig.first()
        mutex.withLock {
            dao.requeueOrphans(System.currentTimeMillis())
            dao.getDispatchedActive().forEach { work.schedule(it.id, needsUnmetered(it, cfg), cfg.waitWhileBatteryLow) }
            scheduledWith = cfg.wifiOnly to cfg.waitWhileBatteryLow
        }
        dispatch()
    }

    private fun needsUnmetered(row: DownloadEntity, cfg: SchedulingConfig) =
        DispatchPlanner.needsUnmetered(row.networkPolicy, cfg)
}

/** The pure part of scheduling, kept separate so it is tested on the JVM. */
object DispatchPlanner {

    data class Plan(val stop: List<Long>, val start: List<DownloadEntity>)

    fun needsUnmetered(policy: NetworkPolicy, cfg: SchedulingConfig) =
        cfg.wifiOnly || policy == NetworkPolicy.UNMETERED_ONLY

    /**
     * @param dispatched rows currently holding a slot
     * @param waiting queued rows without a slot, already in priority order
     */
    fun plan(
        dispatched: List<DownloadEntity>,
        waiting: List<DownloadEntity>,
        cfg: SchedulingConfig,
        unmetered: Boolean,
    ): Plan {
        val canRun = { row: DownloadEntity -> unmetered || !needsUnmetered(row.networkPolicy, cfg) }
        val stop = dispatched.filterNot(canRun).map { it.id }
        val max = cfg.maxConcurrent.coerceIn(SchedulingConfig.ALLOWED_MAX_CONCURRENT)
        val free = (max - (dispatched.size - stop.size)).coerceAtLeast(0)
        // Lowering the limit does not stop running downloads; it just starts fewer new ones.
        val start = waiting.filter(canRun).take(free)
        return Plan(stop, start)
    }
}
