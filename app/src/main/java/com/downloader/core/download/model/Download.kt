package com.downloader.core.download.model

/** Lifecycle of a download. See docs/downloader-blueprint.html, section 3. */
enum class DownloadStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    val isActive: Boolean get() = this == QUEUED || this == RUNNING
}

/** What kind of file it is; decides the folder it is saved in. */
enum class DownloadCategory(val folderName: String) {
    IMAGE("Images"),
    VIDEO("Videos"),
    AUDIO("Audio"),
    DOCUMENT("Documents"),
    ARCHIVE("Archives"),
    APK("Apps"),
    OTHER("Other"),
}

enum class NetworkPolicy { ANY, UNMETERED_ONLY }

/** Where a finished file is saved. */
sealed interface Destination {
    /** Shared storage, sorted by type: Pictures, Movies, Music or Download, each in a "Downloader" folder. */
    data object ByFileType : Destination

    /** Shared storage, everything in Download/Downloader. */
    data object Downloads : Destination

    /** Private to the app; removed when the app is uninstalled. */
    data object AppStorage : Destination

    /** A folder the user picked with the system folder picker (a SAF tree URI). */
    data class Folder(val treeUri: String) : Destination
}

/** How a [Destination] is stored in the database. */
enum class SaveLocation { BY_FILE_TYPE, DOWNLOADS, APP_STORAGE, CUSTOM_FOLDER }

fun Destination.toSaveLocation(): Pair<SaveLocation, String?> = when (this) {
    Destination.ByFileType -> SaveLocation.BY_FILE_TYPE to null
    Destination.Downloads -> SaveLocation.DOWNLOADS to null
    Destination.AppStorage -> SaveLocation.APP_STORAGE to null
    is Destination.Folder -> SaveLocation.CUSTOM_FOLDER to treeUri
}

fun destinationOf(location: SaveLocation, folderUri: String?): Destination = when (location) {
    SaveLocation.BY_FILE_TYPE -> Destination.ByFileType

    SaveLocation.DOWNLOADS -> Destination.Downloads

    SaveLocation.APP_STORAGE -> Destination.AppStorage

    // A folder row without its URI can only come from a bad write; fall back to the default.
    SaveLocation.CUSTOM_FOLDER -> folderUri?.let(Destination::Folder) ?: Destination.ByFileType
}

/** What the caller asks for. Everything except [url] is optional. */
data class DownloadRequest(
    val url: String,
    /** Overrides the name derived from the server response. */
    val fileName: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val networkPolicy: NetworkPolicy = NetworkPolicy.ANY,
    val priority: Int = 0,
    /** Null means the user's "Save to" setting. */
    val destination: Destination? = null,
)

/** A download as the UI sees it. */
data class Download(
    val id: Long,
    val groupId: Long?,
    val url: String,
    val fileName: String?,
    val mimeType: String?,
    val category: DownloadCategory,
    /** -1 when the server did not say how big the file is. */
    val totalBytes: Long,
    val downloadedBytes: Long,
    val status: DownloadStatus,
    val errorMessage: String?,
    /** Where the finished file lives (a file:// or content:// URI). */
    val destinationUri: String?,
    val createdAt: Long,
    val completedAt: Long?,
    /** Smoothed download speed while running. */
    val bytesPerSecond: Double? = null,
) {
    /** Seconds left while running, or null when the size or speed is unknown. */
    val secondsLeft: Long?
        get() {
            val rate = bytesPerSecond ?: return null
            if (status != DownloadStatus.RUNNING || totalBytes <= 0 || rate < 1.0) return null
            return ((totalBytes - downloadedBytes).coerceAtLeast(0) / rate).toLong()
        }

    /** 0..1, or null when the total size is unknown. */
    val progress: Float?
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
}

/** A batch of downloads enqueued together, with its combined progress. */
data class DownloadGroup(
    val id: Long,
    val name: String,
    /** Files in the batch, not counting cancelled ones. */
    val totalFiles: Int,
    val completedFiles: Int,
    val failedFiles: Int,
    /** Queued or running. */
    val activeFiles: Int,
    val pausedFiles: Int,
    val downloadedBytes: Long,
    /** Sum of the known file sizes; null while any unfinished file's size is still unknown. */
    val totalBytes: Long?,
    val createdAt: Long,
    /** Each file's own progress (0..1), summed; used while some sizes are unknown. */
    val fileFractionSum: Double = completedFiles.toDouble(),
) {
    /**
     * By bytes when every size is known. Otherwise each file counts equally, by its own progress,
     * so the bar still moves while files whose size is not known yet wait in the queue.
     */
    val progress: Float
        get() = when {
            totalFiles == 0 -> 0f
            totalBytes != null && totalBytes > 0 -> (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            else -> (fileFractionSum / totalFiles).toFloat().coerceIn(0f, 1f)
        }
}

/** Settings that decide when downloads may run. */
data class SchedulingConfig(
    val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    val wifiOnly: Boolean = false,
    val waitWhileBatteryLow: Boolean = false,
) {
    companion object {
        const val DEFAULT_MAX_CONCURRENT = 3
        val ALLOWED_MAX_CONCURRENT = 1..5
    }
}
