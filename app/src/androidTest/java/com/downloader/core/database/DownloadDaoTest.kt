package com.downloader.core.database

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DownloadDaoTest {

    private lateinit var db: DownloaderDatabase
    private lateinit var dao: DownloadDao

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), DownloaderDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.downloadDao()
    }

    @After fun tearDown() = db.close()

    /** Inserts a queued row that already holds a scheduler slot, as a worker would see it. */
    private suspend fun insert(url: String = "https://x.org/a.pdf", createdAt: Long = 1) =
        dao.insert(
            DownloadEntity(
                url = url,
                headers = mapOf("Authorization" to "Bearer t"),
                dispatched = true,
                createdAt = createdAt,
                updatedAt = createdAt,
            )
        )

    @Test fun storesDefaultsAndHeaders() = runTest {
        val id = insert()
        val row = dao.getById(id)!!
        assertEquals(DownloadStatus.QUEUED, row.status)
        assertEquals(-1L, row.totalBytes)
        assertEquals(mapOf("Authorization" to "Bearer t"), row.headers)
    }

    @Test fun happyPathMovesThroughRunningToCompleted() = runTest {
        val id = insert()
        assertEquals(1, dao.markRunning(id, "/p/1.part", 2))
        assertEquals(1, dao.updateMetadata(id, "a.pdf", "application/pdf", DownloadCategory.DOCUMENT, 100, "\"e\"", null, 3))
        assertEquals(1, dao.updateProgress(id, 40, 100, 4))
        assertEquals(1, dao.markCompleted(id, "file:///d/a.pdf", "a.pdf", 100, 5))

        val row = dao.getById(id)!!
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals(100L, row.downloadedBytes)
        assertEquals(DownloadCategory.DOCUMENT, row.category)
        assertEquals(5L, row.completedAt)
    }

    @Test fun workerWritesCannotOverwriteAPause() = runTest {
        val id = insert()
        dao.markRunning(id, "/p/1.part", 2)
        dao.updateProgress(id, 10, 100, 3)
        assertEquals(1, dao.transition(id, listOf(DownloadStatus.RUNNING), DownloadStatus.PAUSED, 4))

        // Late writes from the worker that is being stopped.
        assertEquals(0, dao.updateProgress(id, 50, 100, 5))
        assertEquals(0, dao.markRetrying(id, "timeout", 5))
        assertEquals(0, dao.requeueIfRunning(id, 5))
        assertEquals(0, dao.markRunning(id, "/p/1.part", 5))

        val row = dao.getById(id)!!
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(10L, row.downloadedBytes)
    }

    @Test fun cancelledDownloadCannotBeCompleted() = runTest {
        val id = insert()
        dao.markRunning(id, "/p/1.part", 2)
        dao.transition(id, listOf(DownloadStatus.RUNNING), DownloadStatus.CANCELLED, 3)
        assertEquals(0, dao.markCompleted(id, "file:///d/a.pdf", "a.pdf", 100, 4))
    }

    @Test fun retryResetsFailedDownloads() = runTest {
        val id = insert()
        dao.markRunning(id, "/p/1.part", 2)
        dao.markFailed(id, "Server returned 404", 3)
        assertEquals(1, dao.resetForRetry(id, 4))
        val row = dao.getById(id)!!
        assertEquals(DownloadStatus.QUEUED, row.status)
        assertEquals(null, row.errorMessage)
    }

    @Test fun workerCannotStartWithoutASlot() = runTest {
        val id = dao.insert(DownloadEntity(url = "https://x.org/b", createdAt = 1, updatedAt = 1))
        assertEquals(0, dao.markRunning(id, "/p/1.part", 2))
        assertEquals(1, dao.markDispatched(id, 2))
        assertEquals(1, dao.markRunning(id, "/p/1.part", 3))
    }

    @Test fun leavingTheActiveStatesFreesTheSlot() = runTest {
        val id = insert()
        dao.markRunning(id, "/p/1.part", 2)
        dao.markCompleted(id, "file:///d/a.pdf", "a.pdf", 100, 3)
        assertEquals(false, dao.getById(id)!!.dispatched)

        val paused = insert("https://x.org/p")
        dao.transition(paused, listOf(DownloadStatus.QUEUED), DownloadStatus.PAUSED, 2)
        assertEquals(false, dao.getById(paused)!!.dispatched)
    }

    @Test fun removingKeepsActiveRowsAndDropsEmptyGroups() = runTest {
        val groupId = dao.insertGroup(DownloadGroupEntity(name = "Trip", createdAt = 1))
        val done = dao.insert(DownloadEntity(url = "https://x.org/d", groupId = groupId, status = DownloadStatus.COMPLETED, createdAt = 1, updatedAt = 1))
        val queued = insert("https://x.org/q")

        assertEquals(1, dao.delete(listOf(done, queued))) // the queued one is not deleted
        assertEquals(1, dao.deleteEmptyGroups())
        assertEquals(null, dao.getById(done))
        assertEquals(DownloadStatus.QUEUED, dao.getById(queued)!!.status)
    }

    @Test fun progressStoresTheSpeed() = runTest {
        val id = insert()
        dao.markRunning(id, "/p/1.part", 2)
        dao.updateProgress(id, 10, 100, 3, bytesPerSecond = 2048.0)
        assertEquals(2048.0, dao.getById(id)!!.bytesPerSecond!!, 0.0)
    }

    @Test fun observeAllListsNewestFirst() = runTest {
        val older = insert("https://x.org/1", createdAt = 1)
        val newer = insert("https://x.org/2", createdAt = 2)
        assertEquals(listOf(newer, older), dao.observeAll().first().map { it.id })
        assertEquals(listOf(older, newer).toSet(), dao.getDispatchedActive().map { it.id }.toSet())
    }
}
