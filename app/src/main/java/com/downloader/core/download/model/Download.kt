package com.downloader.core.download.model

/** Lifecycle of a download. See docs/downloader-blueprint.html, section 3. */
enum class DownloadStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED;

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

/** What the caller asks for. Everything except [url] is optional. */
data class DownloadRequest(
    val url: String,
    /** Overrides the name derived from the server response. */
    val fileName: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val networkPolicy: NetworkPolicy = NetworkPolicy.ANY,
    val priority: Int = 0,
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
) {
    /** 0..1, or null when the total size is unknown. */
    val progress: Float?
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
}
