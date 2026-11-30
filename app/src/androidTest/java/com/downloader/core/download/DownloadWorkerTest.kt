package com.downloader.core.download

import android.content.Context
import androidx.core.net.toUri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.downloader.core.database.DownloadDao
import com.downloader.core.database.DownloadEntity
import com.downloader.core.database.DownloaderDatabase
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.SaveLocation
import com.downloader.core.download.model.SchedulingConfig
import com.downloader.core.notification.DownloadNotifications
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real DownloadWorker on the device: real Room (in memory), real HttpDownloader against a
 * local MockWebServer, real file store. Only WorkManager scheduling, settings and network state
 * are faked.
 */
@RunWith(AndroidJUnit4::class)
class DownloadWorkerTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: DownloaderDatabase
    private lateinit var dao: DownloadDao
    private lateinit var server: MockWebServer
    private val fileStore = AndroidFileStore(context)
    private val content = ByteArray(200_000) { (it % 251).toByte() }

    private val scheduler by lazy {
        DownloadScheduler(
            dao,
            object : WorkScheduler {
                override fun schedule(downloadId: Long, unmeteredOnly: Boolean, batteryNotLow: Boolean, replace: Boolean) = Unit
                override fun cancel(downloadId: Long) = Unit
            },
            object : SchedulingConfigSource {
                override val schedulingConfig = MutableStateFlow(SchedulingConfig())
            },
            object : NetworkStatus {
                override fun isUnmetered() = true
            },
        )
    }

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, DownloaderDatabase::class.java).build()
        dao = db.downloadDao()
        server = MockWebServer().apply { start() }
    }

    @After fun tearDown() {
        server.close()
        db.close()
    }

    private suspend fun queue(path: String, etag: String? = null): Long = dao.insert(
        DownloadEntity(
            url = server.url(path).toString(),
            saveLocation = SaveLocation.APP_STORAGE,
            dispatched = true, // as if the scheduler had given it a slot
            etag = etag,
            createdAt = 0,
            updatedAt = 0,
        ),
    )

    private suspend fun run(id: Long, runAttemptCount: Int = 0): ListenableWorker.Result {
        val factory = object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) = DownloadWorker(
                appContext,
                workerParameters,
                dao,
                HttpDownloader(OkHttpClient()),
                fileStore,
                DownloadNotifications(appContext),
                DownloadLocks(),
                scheduler,
            )
        }
        val worker = TestListenableWorkerBuilder<DownloadWorker>(context)
            .setInputData(workDataOf(DownloadWorker.KEY_DOWNLOAD_ID to id))
            .setRunAttemptCount(runAttemptCount)
            .setWorkerFactory(factory)
            .build()
        return worker.doWork()
    }

    private fun savedFile(uri: String) = File(uri.toUri().path!!)

    @Test fun downloadsAndSavesTheFile() = runTest {
        server.enqueue(
            MockResponse.Builder()
                .addHeader("Content-Type", "application/pdf")
                .addHeader("Content-Disposition", "attachment; filename=\"worker-test.pdf\"")
                .addHeader("ETag", "\"v1\"")
                .body(Buffer().write(content))
                .build(),
        )
        val id = queue("/files/x")

        assertEquals(ListenableWorker.Result.success(), run(id))

        val row = dao.getById(id)!!
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals(DownloadCategory.DOCUMENT, row.category)
        assertEquals(content.size.toLong(), row.totalBytes)
        assertFalse("slot is released", row.dispatched)
        val file = savedFile(row.destinationUri!!)
        assertEquals(row.fileName, file.name)
        assertTrue(file.name.startsWith("worker-test"))
        assertArrayEquals(content, file.readBytes())
        assertFalse(fileStore.partFileFor(id).exists())
        file.delete()
    }

    @Test fun resumesFromThePartialFile() = runTest {
        val id = queue("/files/resume.bin", etag = "\"v1\"")
        fileStore.partFileFor(id).apply {
            parentFile!!.mkdirs()
            writeBytes(content.copyOfRange(0, 50_000))
        }
        server.enqueue(
            MockResponse.Builder()
                .code(206)
                .addHeader("Content-Range", "bytes 50000-199999/200000")
                .body(Buffer().write(content.copyOfRange(50_000, content.size)))
                .build(),
        )

        assertEquals(ListenableWorker.Result.success(), run(id))

        assertEquals("bytes=50000-", server.takeRequest().headers["Range"])
        val row = dao.getById(id)!!
        val file = savedFile(row.destinationUri!!)
        assertArrayEquals(content, file.readBytes())
        file.delete()
    }

    @Test fun serverErrorIsRetriedLater() = runTest {
        server.enqueue(MockResponse.Builder().code(503).build())
        val id = queue("/files/busy.bin")

        assertEquals(ListenableWorker.Result.retry(), run(id))

        val row = dao.getById(id)!!
        assertEquals(DownloadStatus.QUEUED, row.status)
        assertEquals("Server returned 503", row.errorMessage)
        assertEquals(1, row.retryCount)
        assertTrue("keeps its slot while WorkManager backs off", row.dispatched)
    }

    @Test fun lastAttemptOfAServerErrorFails() = runTest {
        server.enqueue(MockResponse.Builder().code(503).build())
        val id = queue("/files/busy.bin")

        assertEquals(ListenableWorker.Result.failure(), run(id, runAttemptCount = DownloadWorker.MAX_ATTEMPTS - 1))
        assertEquals(DownloadStatus.FAILED, dao.getById(id)!!.status)
    }

    @Test fun missingFileFailsAtOnceAndDropsPartialBytes() = runTest {
        server.enqueue(MockResponse.Builder().code(404).build())
        val id = queue("/files/gone.bin")
        fileStore.partFileFor(id).apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(10))
        }

        assertEquals(ListenableWorker.Result.failure(), run(id))

        val row = dao.getById(id)!!
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals("Server returned 404", row.errorMessage)
        assertFalse(row.dispatched)
        assertFalse(fileStore.partFileFor(id).exists())
    }

    @Test fun pausedBeforeStartingDoesNothing() = runTest {
        val id = queue("/files/never.bin")
        dao.transition(id, listOf(DownloadStatus.QUEUED), DownloadStatus.PAUSED, 0)

        assertEquals(ListenableWorker.Result.success(), run(id))
        assertEquals(0, server.requestCount)
        assertEquals(DownloadStatus.PAUSED, dao.getById(id)!!.status)
    }
}
