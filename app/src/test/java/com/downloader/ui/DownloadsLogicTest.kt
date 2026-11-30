package com.downloader.ui

import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadStatus
import com.downloader.ui.add.AddDownloadsLogic
import com.downloader.ui.downloads.BatchCard
import com.downloader.ui.downloads.DownloadsFilter
import com.downloader.ui.downloads.DownloadsLogic
import com.downloader.ui.downloads.StatusFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private fun download(
    id: Long,
    status: DownloadStatus,
    category: DownloadCategory = DownloadCategory.DOCUMENT,
    fileName: String? = "file$id.pdf",
    groupId: Long? = null,
    downloaded: Long = 0,
    total: Long = -1,
    speed: Double? = null,
    error: String? = null,
) = Download(
    id = id, groupId = groupId, url = "https://x.org/$id", fileName = fileName, mimeType = null, category = category,
    totalBytes = total, downloadedBytes = downloaded, status = status, errorMessage = error, destinationUri = null,
    createdAt = id, completedAt = null, bytesPerSecond = speed,
)

private fun group(id: Long, total: Int, completed: Int, active: Int, paused: Int = 0, failed: Int = 0) = DownloadGroup(
    id = id, name = "Batch $id", totalFiles = total, completedFiles = completed, failedFiles = failed,
    activeFiles = active, pausedFiles = paused, downloadedBytes = 0, totalBytes = null, createdAt = 0,
)

class DownloadsLogicTest {

    private val all = listOf(
        download(1, DownloadStatus.RUNNING, groupId = 9, speed = 1000.0),
        download(2, DownloadStatus.PAUSED, DownloadCategory.VIDEO),
        download(3, DownloadStatus.COMPLETED, DownloadCategory.IMAGE),
        download(4, DownloadStatus.FAILED),
        download(5, DownloadStatus.CANCELLED),
        download(6, DownloadStatus.QUEUED, groupId = 9),
    )

    @Test fun `counts by status, ignoring cancelled downloads`() {
        val state = DownloadsLogic.build(all, emptyList(), DownloadsFilter(), emptySet(), emptySet())
        assertEquals(mapOf(StatusFilter.ALL to 5, StatusFilter.ACTIVE to 3, StatusFilter.DONE to 1, StatusFilter.FAILED to 1), state.counts)
        assertEquals(listOf(1L, 2L, 3L, 4L, 6L), state.items.map { it.id })
    }

    @Test fun `status and type filters combine`() {
        val active = DownloadsLogic.build(all, emptyList(), DownloadsFilter(StatusFilter.ACTIVE), emptySet(), emptySet())
        assertEquals(listOf(1L, 2L, 6L), active.items.map { it.id })
        val videos = DownloadsLogic.build(all, emptyList(), DownloadsFilter(category = DownloadCategory.VIDEO), emptySet(), emptySet())
        assertEquals(listOf(2L), videos.items.map { it.id })
    }

    @Test fun `swiped-away rows are hidden and drop out of the counts`() {
        val state = DownloadsLogic.build(all, emptyList(), DownloadsFilter(), hidden = setOf(4L), selection = emptySet())
        assertEquals(0, state.counts[StatusFilter.FAILED])
        assertTrue(state.items.none { it.id == 4L })
    }

    @Test fun `selection keeps only rows that are still shown`() {
        val state = DownloadsLogic.build(all, emptyList(), DownloadsFilter(StatusFilter.DONE), emptySet(), selection = setOf(1L, 3L))
        assertEquals(setOf(3L), state.selection)
    }

    @Test fun `only unfinished batches get a card, with the speed of their running files`() {
        val groups = listOf(group(9, total = 2, completed = 0, active = 2), group(10, total = 3, completed = 3, active = 0))
        val state = DownloadsLogic.build(all, groups, DownloadsFilter(), emptySet(), emptySet())
        assertEquals(listOf(9L), state.batches.map { it.group.id })
        assertEquals(1000.0, state.batches.single().bytesPerSecond!!, 0.0)

        val done = DownloadsLogic.build(all, groups, DownloadsFilter(StatusFilter.DONE), emptySet(), emptySet())
        assertTrue(done.batches.isEmpty())
    }

    @Test fun `status lines read naturally`() {
        assertEquals(
            "50% · 512 KB of 1.0 MB · 100 KB/s · 5 s left",
            DownloadsLogic.statusLine(download(1, DownloadStatus.RUNNING, downloaded = 512 * 1024, total = 1024 * 1024, speed = 102_400.0)),
        )
        assertEquals("Queued", DownloadsLogic.statusLine(download(1, DownloadStatus.QUEUED)))
        assertEquals("Retrying soon · timeout", DownloadsLogic.statusLine(download(1, DownloadStatus.QUEUED, error = "timeout")))
        assertEquals(
            "Failed · Server returned 404",
            DownloadsLogic.statusLine(download(1, DownloadStatus.FAILED, error = "Server returned 404")),
        )
        assertEquals(
            "2.0 MB · Video",
            DownloadsLogic.statusLine(
                download(
                    1,
                    DownloadStatus.COMPLETED,
                    DownloadCategory.VIDEO,
                    total =
                        2L shl 20,
                ),
            ),
        )
    }

    @Test fun `batch line shows files, speed, percent and failures`() {
        val card = BatchCard(group(9, total = 7, completed = 4, active = 2, failed = 1), bytesPerSecond = 12.4 * (1 shl 20))
        assertEquals("4 of 7 · 12.4 MB/s · 57% · 1 failed", DownloadsLogic.batchLine(card))
        val paused = BatchCard(group(9, total = 2, completed = 1, active = 0, paused = 1), null)
        assertEquals("1 of 2 · Paused · 50%", DownloadsLogic.batchLine(paused))
    }

    @Test fun `badge text comes from the extension or the type`() {
        assertEquals("PDF", DownloadsLogic.badgeText(download(1, DownloadStatus.COMPLETED, fileName = "a.pdf")))
        assertEquals("IMA", DownloadsLogic.badgeText(download(1, DownloadStatus.COMPLETED, DownloadCategory.IMAGE, fileName = "photo")))
        assertEquals("FIL", DownloadsLogic.badgeText(download(1, DownloadStatus.QUEUED, DownloadCategory.OTHER, fileName = null)))
    }
}

class AddDownloadsLogicTest {

    @Test fun `batch name uses the shared host`() {
        assertEquals(
            "2 files from example.org",
            AddDownloadsLogic.suggestedBatchName(listOf("https://www.example.org/a", "https://example.org/b")),
        )
        assertEquals("2 links", AddDownloadsLogic.suggestedBatchName(listOf("https://a.org/1", "https://b.org/2")))
    }

    @Test fun `button and summary follow the number of links`() {
        assertEquals("Download", AddDownloadsLogic.submitLabel(1))
        assertEquals("Download 3 files", AddDownloadsLogic.submitLabel(3))
        assertEquals("3 links found · downloads as one batch", AddDownloadsLogic.linksSummary(3))
    }
}
