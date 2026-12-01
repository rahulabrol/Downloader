package com.downloader.core.download.model

/** Lifecycle of a download. See docs/downloader-blueprint.html, section 3. */
public enum class DownloadStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    public val isActive: Boolean get() = this == QUEUED || this == RUNNING
}

/** What kind of file it is; decides the folder it is saved in. */
public enum class DownloadCategory(public val folderName: String) {
    IMAGE("Images"),
    VIDEO("Videos"),
    AUDIO("Audio"),
    DOCUMENT("Documents"),
    ARCHIVE("Archives"),
    APK("Apps"),
    OTHER("Other"),
}

public enum class NetworkPolicy { ANY, UNMETERED_ONLY }

/** Where a finished file is saved. */
public sealed interface Destination {
    /** Shared storage, sorted by type: Pictures, Movies, Music or Download, each in the app's folder ("Downloader" unless DownloaderConfig sets another). */
    public data object ByFileType : Destination

    /** Shared storage, everything in Download/Downloader. */
    public data object Downloads : Destination

    /** Private to the app; removed when the app is uninstalled. */
    public data object AppStorage : Destination

    /** A folder the user picked with the system folder picker (a SAF tree URI). */
    public data class Folder(public val treeUri: String) : Destination
}

/** How a [Destination] is stored in the database. */
internal enum class SaveLocation { BY_FILE_TYPE, DOWNLOADS, APP_STORAGE, CUSTOM_FOLDER }

internal fun Destination.toSaveLocation(): Pair<SaveLocation, String?> = when (this) {
    Destination.ByFileType -> SaveLocation.BY_FILE_TYPE to null
    Destination.Downloads -> SaveLocation.DOWNLOADS to null
    Destination.AppStorage -> SaveLocation.APP_STORAGE to null
    is Destination.Folder -> SaveLocation.CUSTOM_FOLDER to treeUri
}

internal fun destinationOf(location: SaveLocation, folderUri: String?): Destination = when (location) {
    SaveLocation.BY_FILE_TYPE -> Destination.ByFileType

    SaveLocation.DOWNLOADS -> Destination.Downloads

    SaveLocation.APP_STORAGE -> Destination.AppStorage

    // A folder row without its URI can only come from a bad write; fall back to the default.
    SaveLocation.CUSTOM_FOLDER -> folderUri?.let(Destination::Folder) ?: Destination.ByFileType
}

/** What the caller asks for. Everything except [url] is optional. */
public data class DownloadRequest(
    public val url: String,
    /** Overrides the name derived from the server response. */
    public val fileName: String? = null,
    public val headers: Map<String, String> = emptyMap(),
    public val networkPolicy: NetworkPolicy = NetworkPolicy.ANY,
    public val priority: Int = 0,
    /** Null means the user's "Save to" setting. */
    public val destination: Destination? = null,
)

/** A download as the UI sees it. */
public data class Download(
    public val id: Long,
    public val groupId: Long?,
    public val url: String,
    public val fileName: String?,
    public val mimeType: String?,
    public val category: DownloadCategory,
    /** -1 when the server did not say how big the file is. */
    public val totalBytes: Long,
    public val downloadedBytes: Long,
    public val status: DownloadStatus,
    public val errorMessage: String?,
    /** Where the finished file lives (a file:// or content:// URI). */
    public val destinationUri: String?,
    public val createdAt: Long,
    public val completedAt: Long?,
    /** Smoothed download speed while running. */
    public val bytesPerSecond: Double? = null,
) {
    /** Seconds left while running, or null when the size or speed is unknown. */
    public val secondsLeft: Long?
        get() {
            val rate = bytesPerSecond ?: return null
            if (status != DownloadStatus.RUNNING || totalBytes <= 0 || rate < 1.0) return null
            return ((totalBytes - downloadedBytes).coerceAtLeast(0) / rate).toLong()
        }

    /** 0..1, or null when the total size is unknown. */
    public val progress: Float?
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
}

/** A batch of downloads enqueued together, with its combined progress. */
public data class DownloadGroup(
    public val id: Long,
    public val name: String,
    /** Files in the batch, not counting cancelled ones. */
    public val totalFiles: Int,
    public val completedFiles: Int,
    public val failedFiles: Int,
    /** Queued or running. */
    public val activeFiles: Int,
    public val pausedFiles: Int,
    public val downloadedBytes: Long,
    /** Sum of the known file sizes; null while any unfinished file's size is still unknown. */
    public val totalBytes: Long?,
    public val createdAt: Long,
    /** Each file's own progress (0..1), summed; used while some sizes are unknown. */
    internal val fileFractionSum: Double = completedFiles.toDouble(),
) {
    /**
     * By bytes when every size is known. Otherwise each file counts equally, by its own progress,
     * so the bar still moves while files whose size is not known yet wait in the queue.
     */
    public val progress: Float
        get() = when {
            totalFiles == 0 -> 0f
            totalBytes != null && totalBytes > 0 -> (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
            else -> (fileFractionSum / totalFiles).toFloat().coerceIn(0f, 1f)
        }
}

/** Settings that decide when downloads may run. */
public data class SchedulingConfig(
    public val maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    public val wifiOnly: Boolean = false,
    public val waitWhileBatteryLow: Boolean = false,
) {
    public companion object {
        public const val DEFAULT_MAX_CONCURRENT: Int = 3
        public val ALLOWED_MAX_CONCURRENT: IntRange = 1..5
    }
}
