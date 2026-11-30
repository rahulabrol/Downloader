package com.downloader.ui.downloads

import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.notification.NotificationText

enum class StatusFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    DONE("Done"),
    FAILED("Failed"),
    ;

    fun matches(status: DownloadStatus) = when (this) {
        ALL -> status != DownloadStatus.CANCELLED
        ACTIVE -> status == DownloadStatus.QUEUED || status == DownloadStatus.RUNNING || status == DownloadStatus.PAUSED
        DONE -> status == DownloadStatus.COMPLETED
        FAILED -> status == DownloadStatus.FAILED
    }
}

data class DownloadsFilter(
    val status: StatusFilter = StatusFilter.ALL,
    /** Null means every type. */
    val category: DownloadCategory? = null,
)

/** A batch with unfinished files, shown as a card above the list. */
data class BatchCard(val group: DownloadGroup, val bytesPerSecond: Double?) {
    val paused get() = group.activeFiles == 0 && group.pausedFiles > 0
}

data class DownloadsUiState(
    val items: List<Download> = emptyList(),
    val batches: List<BatchCard> = emptyList(),
    val filter: DownloadsFilter = DownloadsFilter(),
    val counts: Map<StatusFilter, Int> = emptyMap(),
    /** File types that appear in the list, for the type chips. */
    val categories: List<DownloadCategory> = emptyList(),
    val selection: Set<Long> = emptySet(),
    /** True until the first database read arrives. */
    val loading: Boolean = true,
) {
    val selecting get() = selection.isNotEmpty()
    val selectedItems get() = items.filter { it.id in selection }
}

/** Pure functions behind the Downloads screen, tested on the JVM. */
object DownloadsLogic {

    fun build(
        all: List<Download>,
        groups: List<DownloadGroup>,
        filter: DownloadsFilter,
        hidden: Set<Long>,
        selection: Set<Long>,
    ): DownloadsUiState {
        val visible = all.filter { it.id !in hidden }
        val counts = StatusFilter.entries.associateWith { f -> visible.count { f.matches(it.status) } }
        val items = visible.filter { filter.status.matches(it.status) && (filter.category == null || it.category == filter.category) }
        val showBatches = filter.status == StatusFilter.ALL || filter.status == StatusFilter.ACTIVE
        val batches = if (!showBatches) {
            emptyList()
        } else {
            groups
                .filter { it.totalFiles > 0 && it.activeFiles + it.pausedFiles > 0 }
                .map { group ->
                    val speed = visible.filter { it.groupId == group.id && it.status == DownloadStatus.RUNNING }
                        .mapNotNull { it.bytesPerSecond }
                    BatchCard(group, speed.takeIf { it.isNotEmpty() }?.sum())
                }
        }
        return DownloadsUiState(
            items = items,
            batches = batches,
            filter = filter,
            counts = counts,
            categories = visible.filter { it.status != DownloadStatus.CANCELLED }.map { it.category }.distinct().sortedBy { it.ordinal },
            // Drop selected ids that are no longer on screen.
            selection = selection intersect items.mapTo(HashSet()) { it.id },
            loading = false,
        )
    }

    /** The second line of a row. */
    fun statusLine(d: Download): String = when (d.status) {
        DownloadStatus.RUNNING -> NotificationText.progress(d.downloadedBytes, d.totalBytes, d.bytesPerSecond, d.secondsLeft)
        DownloadStatus.QUEUED -> if (d.errorMessage != null) "Retrying soon · ${d.errorMessage}" else "Queued"
        DownloadStatus.PAUSED -> "Paused · " + NotificationText.progress(d.downloadedBytes, d.totalBytes, null, null)
        DownloadStatus.COMPLETED -> "${NotificationText.formatBytes(d.totalBytes)} · ${categoryLabel(d.category)}"
        DownloadStatus.FAILED -> "Failed · ${d.errorMessage ?: "unknown error"}"
        DownloadStatus.CANCELLED -> "Cancelled"
    }

    /** "4 of 7 · 12.4 MB/s · 58%" */
    fun batchLine(card: BatchCard): String {
        val g = card.group
        val parts = mutableListOf("${g.completedFiles} of ${g.totalFiles}")
        if (card.paused) parts += "Paused"
        card.bytesPerSecond?.takeIf { it >= 1 }?.let { parts += "${NotificationText.formatBytes(it.toLong())}/s" }
        parts += "${(g.progress * 100).toInt()}%"
        if (g.failedFiles > 0) parts += "${g.failedFiles} failed"
        return parts.joinToString(" · ")
    }

    fun categoryLabel(category: DownloadCategory) = when (category) {
        DownloadCategory.IMAGE -> "Image"
        DownloadCategory.VIDEO -> "Video"
        DownloadCategory.AUDIO -> "Audio"
        DownloadCategory.DOCUMENT -> "Document"
        DownloadCategory.ARCHIVE -> "Archive"
        DownloadCategory.APK -> "App"
        DownloadCategory.OTHER -> "File"
    }

    fun categoryChipLabel(category: DownloadCategory) = when (category) {
        DownloadCategory.IMAGE -> "Images"
        DownloadCategory.VIDEO -> "Videos"
        DownloadCategory.AUDIO -> "Audio"
        DownloadCategory.DOCUMENT -> "Documents"
        DownloadCategory.ARCHIVE -> "Archives"
        DownloadCategory.APK -> "Apps"
        DownloadCategory.OTHER -> "Other"
    }

    /** Up to four letters for the type badge: "PDF", "MP4", "JPG". */
    fun badgeText(d: Download): String {
        val ext = d.fileName?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() && it.length <= 4 }
        return (ext ?: categoryLabel(d.category).take(3)).uppercase()
    }

    /** True if swiping the row should cancel it (rather than remove it from the list). */
    fun isActive(d: Download) = StatusFilter.ACTIVE.matches(d.status)
}
