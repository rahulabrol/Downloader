package com.downloader.core.notification

import com.downloader.core.download.DownloadText
import com.downloader.core.download.TransferRateMeter
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTextTest {

    @Test fun `progress text includes only what is known`() {
        assertEquals(
            "62% · 313 MB of 504 MB · 8.1 MB/s · 24 s left",
            DownloadText.progress(313L shl 20, 504L shl 20, 8.1 * (1 shl 20), 24),
        )
        assertEquals("1.5 MB", DownloadText.progress(3L shl 19, -1, null, null))
        assertEquals("0% · 0 B of 10.0 KB", DownloadText.progress(0, 10_240, null, null))
    }

    @Test fun `durations read naturally`() {
        assertEquals("42 s", DownloadText.formatDuration(42))
        assertEquals("2 min", DownloadText.formatDuration(125))
        assertEquals("2 h", DownloadText.formatDuration(7200))
        assertEquals("2 h 1 min", DownloadText.formatDuration(7260))
    }

    @Test fun `bytes use binary units`() {
        assertEquals("512 B", DownloadText.formatBytes(512))
        assertEquals("1.0 KB", DownloadText.formatBytes(1024))
        assertEquals("100 MB", DownloadText.formatBytes(100L shl 20))
        assertEquals("1.0 GB", DownloadText.formatBytes(1L shl 30))
    }
}

class TransferRateMeterTest {

    private val second = 1_000_000_000L

    @Test fun `measures a steady rate and the time left`() {
        val meter = TransferRateMeter(smoothing = 1.0)
        meter.update(0, 0)
        assertNull(meter.bytesPerSecond)
        meter.update(1_000_000, second)
        assertEquals(1_000_000.0, meter.bytesPerSecond!!, 0.1)
        assertEquals(9L, meter.secondsLeft(1_000_000, 10_000_000))
    }

    @Test fun `ignores samples that come too close together`() {
        val meter = TransferRateMeter(smoothing = 1.0)
        meter.update(0, 0)
        meter.update(5_000_000, second / 10) // 100 ms later: folded into the next sample
        assertNull(meter.bytesPerSecond)
        meter.update(1_000_000, second)
        assertEquals(1_000_000.0, meter.bytesPerSecond!!, 0.1)
    }

    @Test fun `a restart from zero resets the rate`() {
        val meter = TransferRateMeter(smoothing = 1.0)
        meter.update(0, 0)
        meter.update(1_000_000, second)
        meter.update(0, 2 * second)
        assertNull(meter.bytesPerSecond)
        assertNull(meter.secondsLeft(0, 100))
    }
}

class DownloadTransitionsTest {

    private fun download(id: Long, status: DownloadStatus, groupId: Long? = null) = Download(
        id = id, groupId = groupId, url = "https://x.org/$id", fileName = "$id.bin", mimeType = null,
        category = DownloadCategory.OTHER, totalBytes = 100, downloadedBytes = 50, status = status,
        errorMessage = null, destinationUri = null, createdAt = 0, completedAt = null,
    )

    @Test fun `the first snapshot announces nothing`() {
        val t = DownloadTransitions()
        assertTrue(t.update(listOf(download(1, DownloadStatus.COMPLETED), download(2, DownloadStatus.FAILED))).isEmpty())
    }

    @Test fun `status changes become notifications`() {
        val t = DownloadTransitions()
        t.update(listOf(download(1, DownloadStatus.RUNNING)))

        val paused = t.update(listOf(download(1, DownloadStatus.PAUSED)))
        assertEquals(listOf(DownloadTransitions.Event.Paused(download(1, DownloadStatus.PAUSED))), paused)

        assertEquals(listOf(DownloadTransitions.Event.Clear(1)), t.update(listOf(download(1, DownloadStatus.QUEUED))))
        assertTrue(t.update(listOf(download(1, DownloadStatus.RUNNING))).isEmpty())

        val done = t.update(listOf(download(1, DownloadStatus.COMPLETED)))
        assertTrue(done.single() is DownloadTransitions.Event.Completed)
    }

    @Test fun `progress updates with the same status are ignored`() {
        val t = DownloadTransitions()
        t.update(listOf(download(1, DownloadStatus.RUNNING)))
        repeat(5) { assertTrue(t.update(listOf(download(1, DownloadStatus.RUNNING))).isEmpty()) }
    }

    @Test fun `failures and cancels are announced and cleared`() {
        val t = DownloadTransitions()
        t.update(listOf(download(1, DownloadStatus.RUNNING), download(2, DownloadStatus.PAUSED)))
        assertTrue(
            t.update(
                listOf(download(1, DownloadStatus.FAILED), download(2, DownloadStatus.PAUSED)),
            ).single() is DownloadTransitions.Event.Failed,
        )
        assertEquals(
            listOf(DownloadTransitions.Event.Clear(1), DownloadTransitions.Event.Clear(2)),
            t.update(listOf(download(1, DownloadStatus.QUEUED), download(2, DownloadStatus.CANCELLED))),
        )
    }

    @Test fun `removing a download from the list clears its notice`() {
        val t = DownloadTransitions()
        t.update(listOf(download(1, DownloadStatus.COMPLETED), download(2, DownloadStatus.COMPLETED)))
        assertEquals(listOf(DownloadTransitions.Event.Clear(1)), t.update(listOf(download(2, DownloadStatus.COMPLETED))))
    }

    @Test fun `downloads in a batch are left to the batch notification`() {
        val t = DownloadTransitions()
        t.update(listOf(download(1, DownloadStatus.RUNNING, groupId = 7)))
        assertTrue(t.update(listOf(download(1, DownloadStatus.COMPLETED, groupId = 7))).isEmpty())
    }
}

class BatchTransitionsTest {

    private fun group(completed: Int, active: Int, paused: Int = 0, failed: Int = 0, total: Int = 10, bytes: Long = 0) = DownloadGroup(
        id = 1, name = "Trip", totalFiles = total, completedFiles = completed, failedFiles = failed,
        activeFiles = active, pausedFiles = paused, downloadedBytes = bytes, totalBytes = null, createdAt = 0,
    )

    @Test fun `progress is posted only when what it shows changes`() {
        val t = BatchTransitions()
        assertTrue(t.update(listOf(group(0, 10))).single() is BatchTransitions.Event.Progress)
        assertTrue(t.update(listOf(group(0, 10, bytes = 500))).isEmpty()) // same files, same percent
        assertTrue(t.update(listOf(group(1, 9))).single() is BatchTransitions.Event.Progress)
    }

    @Test fun `pausing changes the summary`() {
        val t = BatchTransitions()
        t.update(listOf(group(2, 8)))
        assertTrue(t.update(listOf(group(2, 0, paused = 8))).single() is BatchTransitions.Event.Progress)
    }

    @Test fun `finishing posts one done notice, with failures counted`() {
        val t = BatchTransitions()
        t.update(listOf(group(8, 2)))
        val done = t.update(listOf(group(9, 0, failed = 1)))
        assertEquals(BatchTransitions.Event.Finished(group(9, 0, failed = 1)), done.single())
        assertTrue(t.update(listOf(group(9, 0, failed = 1))).isEmpty())
    }

    @Test fun `a fully cancelled batch is cleared, not announced`() {
        val t = BatchTransitions()
        t.update(listOf(group(0, 10)))
        assertEquals(listOf(BatchTransitions.Event.Clear(1)), t.update(listOf(group(0, 0, total = 0))))
    }

    @Test fun `batches already finished when the app starts are not announced`() {
        val t = BatchTransitions()
        assertTrue(t.update(listOf(group(10, 0))).isEmpty())
    }
}
