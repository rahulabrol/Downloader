package com.downloader.core.download

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloadEntity
import com.downloader.core.database.DownloadGroupEntity
import com.downloader.core.database.DownloaderDatabase
import com.downloader.core.database.toGroup
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.NetworkPolicy
import com.downloader.core.download.model.SchedulingConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The scheduler against a real (in-memory) database, with WorkManager, settings and network faked. */
@RunWith(AndroidJUnit4::class)
class DownloadSchedulerTest {

    private class FakeWork : WorkScheduler {
        val scheduled = mutableMapOf<Long, Boolean>() // id → unmeteredOnly
        val cancelled = mutableListOf<Long>()
        var replaced = 0
        override fun schedule(downloadId: Long, unmeteredOnly: Boolean, batteryNotLow: Boolean, replace: Boolean) {
            scheduled[downloadId] = unmeteredOnly
            if (replace) replaced++
        }
        override fun cancel(downloadId: Long) {
            scheduled.remove(downloadId)
            cancelled += downloadId
        }
    }

    private class FakeConfig : SchedulingConfigSource {
        override val schedulingConfig = MutableStateFlow(SchedulingConfig())
    }

    private class FakeNetwork(var unmetered: Boolean = true) : NetworkStatus {
        override fun isUnmetered() = unmetered
    }

    private lateinit var db: DownloaderDatabase
    private lateinit var dao: DownloadDao
    private val work = FakeWork()
    private val config = FakeConfig()
    private val network = FakeNetwork()
    private lateinit var scheduler: DownloadScheduler

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), DownloaderDatabase::class.java).build()
        dao = db.downloadDao()
        scheduler = DownloadScheduler(dao, work, config, network)
    }

    @After fun tearDown() = db.close()

    private suspend fun queue(count: Int, policy: NetworkPolicy = NetworkPolicy.ANY, priority: Int = 0, groupId: Long? = null) =
        (1..count).map {
            dao.insert(
                DownloadEntity(
                    url = "https://x.org/$it",
                    networkPolicy = policy,
                    priority = priority,
                    groupId = groupId,
                    createdAt = System.nanoTime(),
                    updatedAt = 0,
                ),
            )
        }

    private suspend fun dispatchedIds() = dao.getDispatchedActive().map { it.id }.toSet()

    /** What a worker does when its download finishes. */
    private suspend fun finish(id: Long) {
        dao.markRunning(id, "/p/$id.part", 0)
        dao.markCompleted(id, "file:///d/$id", "$id", 1, 0)
        work.scheduled.remove(id)
        scheduler.dispatch()
    }

    @Test fun twentyQueuedDownloadsRunThreeAtATime() = runTest {
        val ids = queue(20)
        scheduler.dispatch()
        assertEquals(ids.take(3).toSet(), dispatchedIds())
        assertEquals(ids.take(3).toSet(), work.scheduled.keys)

        finish(ids[0])
        assertEquals(setOf(ids[1], ids[2], ids[3]), dispatchedIds())

        // Every download eventually gets its turn, never more than three at once.
        for (id in ids.drop(1)) {
            assertTrue(dispatchedIds().size <= 3)
            finish(id)
        }
        assertTrue(dispatchedIds().isEmpty())
        assertEquals(20, dao.observeAll().first().count { it.status == DownloadStatus.COMPLETED })
    }

    @Test fun dispatchIsIdempotent() = runTest {
        queue(5)
        repeat(4) { scheduler.dispatch() }
        assertEquals(3, dispatchedIds().size)
    }

    @Test fun higherPriorityGoesFirst() = runTest {
        queue(3)
        val urgent = queue(1, priority = 10).single()
        scheduler.dispatch()
        assertTrue(urgent in dispatchedIds())
    }

    @Test fun raisingTheLimitStartsMore() = runTest {
        queue(6)
        scheduler.dispatch()
        config.schedulingConfig.value = SchedulingConfig(maxConcurrent = 5)
        scheduler.dispatch()
        assertEquals(5, dispatchedIds().size)
    }

    @Test fun pausingFreesTheSlotForTheNextDownload() = runTest {
        val ids = queue(4)
        scheduler.dispatch()
        dao.transition(ids[0], listOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING), DownloadStatus.PAUSED, 0)
        scheduler.dispatch()
        assertEquals(setOf(ids[1], ids[2], ids[3]), dispatchedIds())
    }

    @Test fun losingWifiStopsWifiOnlyDownloadsAndStartsOthers() = runTest {
        val wifiOnly = queue(2, NetworkPolicy.UNMETERED_ONLY)
        val any = queue(3)
        scheduler.dispatch()
        assertEquals((wifiOnly + any.first()).toSet(), dispatchedIds())
        assertEquals(true, work.scheduled[wifiOnly[0]])

        network.unmetered = false
        scheduler.dispatch()
        assertEquals(any.toSet(), dispatchedIds())
        assertEquals(wifiOnly.toSet(), work.cancelled.toSet())
        assertEquals(DownloadStatus.QUEUED, dao.getById(wifiOnly[0])!!.status)
    }

    @Test fun changingWifiOnlyReschedulesQueuedWork() = runTest {
        queue(2)
        scheduler.dispatch()
        config.schedulingConfig.value = SchedulingConfig(wifiOnly = true)
        scheduler.dispatch()
        assertEquals(2, work.replaced)
        assertTrue(work.scheduled.values.all { it })
    }

    @Test fun orphanedRunningRowsAreRequeuedOnStart() = runTest {
        val id = dao.insert(DownloadEntity(url = "https://x.org/o", status = DownloadStatus.RUNNING, createdAt = 0, updatedAt = 0))
        scheduler.reschedule()
        assertEquals(DownloadStatus.QUEUED, dao.getById(id)!!.status)
        assertTrue(id in dispatchedIds())
    }

    @Test fun groupProgressCountsFilesAndBytes() = runTest {
        val groupId = dao.insertGroup(DownloadGroupEntity(name = "Trip", createdAt = 1))
        val ids = queue(4, groupId = groupId)
        scheduler.dispatch()

        dao.markRunning(ids[0], "/p", 0)
        dao.updateMetadata(ids[0], "a.jpg", "image/jpeg", DownloadCategory.IMAGE, 100, null, null, 0)
        dao.updateProgress(ids[0], 50, 100, 0)
        dao.markRunning(ids[1], "/p", 0)
        dao.markCompleted(ids[1], "file:///b", "b.jpg", 200, 0)
        dao.transition(ids[3], listOf(DownloadStatus.QUEUED), DownloadStatus.CANCELLED, 0)

        val group = dao.observeGroup(groupId).first()!!
        assertEquals(3, group.totalFiles) // the cancelled file drops out
        assertEquals(1, group.completedFiles)
        assertEquals(2, group.activeFiles)
        assertEquals(250L, group.downloadedBytes)
        assertEquals(1, group.unknownSizes) // ids[2] has not started yet
        assertNull(group.toGroup().totalBytes) // so the batch shows progress per file for now
        // 0.5 (half of ids[0]) + 1 (ids[1] done) + 0 (ids[2] not started), over 3 files.
        assertEquals(0.5f, group.toGroup().progress, 0.001f)
    }

    @Test fun pausingAGroupPausesOnlyItsActiveFiles() = runTest {
        val groupId = dao.insertGroup(DownloadGroupEntity(name = "Trip", createdAt = 1))
        val inGroup = queue(3, groupId = groupId)
        val other = queue(1).single()
        scheduler.dispatch()
        dao.markRunning(inGroup[0], "/p", 0)
        dao.markCompleted(inGroup[0], "file:///a", "a", 1, 0)

        dao.transitionGroup(groupId, listOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING), DownloadStatus.PAUSED, 0)
        scheduler.dispatch()

        val statuses = inGroup.map { dao.getById(it)!!.status }
        assertEquals(listOf(DownloadStatus.COMPLETED, DownloadStatus.PAUSED, DownloadStatus.PAUSED), statuses)
        assertEquals(setOf(other), dispatchedIds())
    }
}
