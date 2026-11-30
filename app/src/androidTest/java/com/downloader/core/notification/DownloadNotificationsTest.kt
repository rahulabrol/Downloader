package com.downloader.core.notification

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadStatus
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Posts real notifications on the device and reads them back from the system. */
@RunWith(AndroidJUnit4::class)
class DownloadNotificationsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val notifications = DownloadNotifications(context)
    private val system = context.getSystemService(NotificationManager::class.java)
    private val baseId = 900_000L + (System.nanoTime() % 1000)

    @Before fun grantPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        notifications.ensureChannels()
    }

    @After fun clear() = system.cancelAll()

    private fun download(id: Long, status: DownloadStatus, uri: String? = null, error: String? = null) = Download(
        id = id, groupId = null, url = "https://x.org/report.pdf", fileName = "report.pdf",
        mimeType = "application/pdf", category = DownloadCategory.DOCUMENT, totalBytes = 1_000_000,
        downloadedBytes = 420_000, status = status, errorMessage = error, destinationUri = uri,
        createdAt = 0, completedAt = null,
    )

    private fun current(id: Int) = system.activeNotifications.firstOrNull { it.id == id }?.notification

    /** notify() is handled asynchronously by the system, so wait briefly for it to show up. */
    private fun posted(id: Int): android.app.Notification? {
        repeat(30) {
            current(id)?.let { return it }
            Thread.sleep(100)
        }
        return null
    }

    /** The reverse: wait briefly for a notification to go away. */
    private fun gone(id: Int): Boolean {
        repeat(30) {
            if (current(id) == null) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun actionTitles(id: Int) = posted(id)!!.actions.orEmpty().map { it.title.toString() }

    @Test fun pausedNotificationOffersResumeAndCancel() {
        notifications.showPaused(download(baseId, DownloadStatus.PAUSED))
        assertEquals(listOf("Resume", "Cancel"), actionTitles(DownloadNotifications.statusId(baseId)))
    }

    @Test fun failedNotificationOffersRetryAndShowsTheReason() {
        notifications.showFailed(download(baseId + 1, DownloadStatus.FAILED, error = "Server returned 404"))
        val n = posted(DownloadNotifications.statusId(baseId + 1))!!
        assertEquals("Server returned 404", n.extras.getCharSequence("android.text").toString())
        assertEquals(listOf("Retry"), actionTitles(DownloadNotifications.statusId(baseId + 1)))
    }

    @Test fun completedAppStorageFileOpensThroughTheFileProvider() {
        val file = File(context.filesDir, "downloads/Documents/notify-test.pdf").apply {
            parentFile!!.mkdirs()
            writeText("x")
        }
        notifications.showCompleted(download(baseId + 2, DownloadStatus.COMPLETED, uri = Uri.fromFile(file).toString()))
        assertNotNull(posted(DownloadNotifications.statusId(baseId + 2))!!.contentIntent)
        file.delete()
    }

    @Test fun clearingRemovesTheStatusNotification() {
        notifications.showPaused(download(baseId + 3, DownloadStatus.PAUSED))
        assertNotNull(posted(DownloadNotifications.statusId(baseId + 3)))
        notifications.clearStatus(baseId + 3)
        assertTrue(gone(DownloadNotifications.statusId(baseId + 3)))
    }

    @Test fun batchProgressThenFinished() {
        val group = DownloadGroup(
            id = baseId, name = "Trip", totalFiles = 5, completedFiles = 2, failedFiles = 0, activeFiles = 3,
            pausedFiles = 0, downloadedBytes = 0, totalBytes = null, createdAt = 0,
        )
        notifications.showBatchProgress(group)
        assertEquals(listOf("Pause all", "Cancel"), actionTitles(DownloadNotifications.batchProgressId(baseId)))

        notifications.showBatchFinished(group.copy(completedFiles = 4, failedFiles = 1, activeFiles = 0))
        assertTrue(gone(DownloadNotifications.batchProgressId(baseId)))
        assertEquals(listOf("Retry failed"), actionTitles(DownloadNotifications.batchFinishedId(baseId)))
    }
}
