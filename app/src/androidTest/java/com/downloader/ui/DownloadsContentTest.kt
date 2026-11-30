package com.downloader.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadStatus
import com.downloader.ui.downloads.BatchCard
import com.downloader.ui.downloads.DownloadsActions
import com.downloader.ui.downloads.DownloadsContent
import com.downloader.ui.downloads.DownloadsFilter
import com.downloader.ui.downloads.DownloadsLogic
import com.downloader.ui.downloads.StatusFilter
import com.downloader.ui.theme.DownloaderTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Downloads screen's content with fixed state; callbacks are recorded instead of running. */
@RunWith(AndroidJUnit4::class)
class DownloadsContentTest {

    @get:Rule val compose = createComposeRule()

    private fun download(id: Long, status: DownloadStatus, name: String, groupId: Long? = null) = Download(
        id = id, groupId = groupId, url = "https://x.org/$name", fileName = name, mimeType = null,
        category = DownloadCategory.DOCUMENT, totalBytes = 1000, downloadedBytes = 420, status = status,
        errorMessage = if (status == DownloadStatus.FAILED) "Server returned 404" else null,
        destinationUri = null, createdAt = id, completedAt = null, bytesPerSecond = 100.0,
    )

    private val downloads = listOf(
        download(1, DownloadStatus.RUNNING, "trailer.mp4", groupId = 7),
        download(2, DownloadStatus.FAILED, "dataset.zip"),
        download(3, DownloadStatus.COMPLETED, "report.pdf"),
    )
    private val groups = listOf(
        DownloadGroup(7, "Trip photos", 3, 1, 0, 2, 0, 0, null, 0),
    )

    private class Recorder : DownloadsActions {
        val calls = mutableListOf<String>()
        override fun onStatusFilter(filter: StatusFilter) {
            calls += "filter:$filter"
        }
        override fun onCategoryFilter(category: DownloadCategory?) {
            calls += "category:$category"
        }
        override fun onRowAction(download: Download) {
            calls += "action:${download.id}"
        }
        override fun onOpen(download: Download) {
            calls += "open:${download.id}"
        }
        override fun onDismiss(download: Download) {
            calls += "dismiss:${download.id}"
        }
        override fun onToggleSelection(download: Download) {
            calls += "select:${download.id}"
        }
        override fun onSelectAll() {
            calls += "selectAll"
        }
        override fun onClearSelection() {
            calls += "clear"
        }
        override fun onPauseSelected() {
            calls += "pauseSelected"
        }
        override fun onResumeSelected() {
            calls += "resumeSelected"
        }
        override fun onRemoveSelected(deleteFiles: Boolean) {
            calls += "remove:$deleteFiles"
        }
        override fun onBatchPauseResume(card: BatchCard) {
            calls += "batch:${card.group.id}"
        }
        override fun onBatchCancel(card: BatchCard) {
            calls += "batchCancel:${card.group.id}"
        }
        override fun onAdd() {
            calls += "add"
        }
    }

    private fun show(filter: DownloadsFilter = DownloadsFilter(), selection: Set<Long> = emptySet()): Recorder {
        val recorder = Recorder()
        compose.setContent {
            DownloaderTheme(dynamicColor = false) {
                DownloadsContent(DownloadsLogic.build(downloads, groups, filter, emptySet(), selection), recorder)
            }
        }
        return recorder
    }

    @Test fun showsRowsBatchAndCounts() {
        show()
        compose.onNodeWithText("trailer.mp4").assertIsDisplayed()
        compose.onNodeWithText("Failed · Server returned 404").assertIsDisplayed()
        compose.onNodeWithText("Trip photos").assertIsDisplayed()
        compose.onNodeWithText("All 3").assertIsDisplayed()
        compose.onNodeWithText("Failed 1").assertIsDisplayed()
    }

    @Test fun rowButtonsAndTapsReachTheCallbacks() {
        val recorder = show()
        compose.onNodeWithTag("action_2").performClick() // Retry the failed one
        compose.onNodeWithTag("row_3").performClick() // Open the finished one
        compose.onNodeWithTag("row_1").performTouchInput { longClick() }
        compose.onNodeWithTag("filter_FAILED").performClick()
        compose.onNodeWithTag("add_button").performClick()
        assertEquals(listOf("action:2", "open:3", "select:1", "filter:FAILED", "add"), recorder.calls)
    }

    @Test fun selectionModeShowsBulkActionsAndConfirmsRemoval() {
        val recorder = show(selection = setOf(2L, 3L))
        compose.onNodeWithText("2 selected").assertIsDisplayed()
        compose.onNodeWithTag("row_2").performClick()
        compose.onNodeWithContentDescription("Remove selected").performClick()
        compose.onNodeWithText("Remove 2 downloads?").assertIsDisplayed()
        compose.onNodeWithText("Also delete the saved files").performClick()
        // Each row's swipe background also says "Remove"; the dialog button is the clickable one.
        compose.onNode(hasText("Remove") and hasClickAction()).performClick()
        assertEquals(listOf("select:2", "remove:true"), recorder.calls)
    }

    @Test fun emptyFilterExplainsItself() {
        val recorder = Recorder()
        compose.setContent {
            DownloaderTheme(dynamicColor = false) {
                DownloadsContent(DownloadsLogic.build(emptyList(), emptyList(), DownloadsFilter(), emptySet(), emptySet()), recorder)
            }
        }
        compose.onNodeWithText("No downloads yet").assertIsDisplayed()
    }
}
