package com.downloader.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadGroup
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.NetworkPolicy
import com.downloader.core.download.model.SaveLocation
import com.downloader.core.download.model.destinationOf

@Entity(
    tableName = "downloads",
    indices = [Index("status"), Index("groupId"), Index("url")],
)
internal data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupId: Long? = null,
    val url: String,
    /** Name chosen by the caller; when null the name comes from the response. */
    val requestedFileName: String? = null,
    val fileName: String? = null,
    val mimeType: String? = null,
    val category: DownloadCategory = DownloadCategory.OTHER,
    @ColumnInfo(defaultValue = "-1") val totalBytes: Long = -1,
    val downloadedBytes: Long = 0,
    /** Smoothed speed while running; meaningless in other states. */
    val bytesPerSecond: Double? = null,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val etag: String? = null,
    val lastModified: String? = null,
    val destinationUri: String? = null,
    val tempPath: String? = null,
    val errorMessage: String? = null,
    val retryCount: Int = 0,
    val headers: Map<String, String> = emptyMap(),
    val networkPolicy: NetworkPolicy = NetworkPolicy.ANY,
    val priority: Int = 0,
    @ColumnInfo(defaultValue = "BY_FILE_TYPE") val saveLocation: SaveLocation = SaveLocation.BY_FILE_TYPE,
    /** SAF tree URI when [saveLocation] is CUSTOM_FOLDER. */
    val folderUri: String? = null,
    /** True while the scheduler has given this row a slot (WorkManager work exists for it). */
    @ColumnInfo(defaultValue = "0") val dispatched: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long? = null,
) {
    val destination get() = destinationOf(saveLocation, folderUri)
}

internal fun DownloadEntity.toDownload() = Download(
    id = id,
    groupId = groupId,
    url = url,
    fileName = fileName ?: requestedFileName,
    mimeType = mimeType,
    category = category,
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    bytesPerSecond = bytesPerSecond,
    status = status,
    errorMessage = errorMessage,
    destinationUri = destinationUri,
    createdAt = createdAt,
    completedAt = completedAt,
)

@Entity(tableName = "download_groups")
internal data class DownloadGroupEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String, val createdAt: Long)

/** Row shape of the group progress query. */
internal data class DownloadGroupProgressRow(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val totalFiles: Int,
    val completedFiles: Int,
    val failedFiles: Int,
    val activeFiles: Int,
    val pausedFiles: Int,
    val downloadedBytes: Long,
    val knownTotalBytes: Long,
    val unknownSizes: Int,
    /** Each file's own progress (0..1), summed. */
    val fileFractionSum: Double,
)

internal fun DownloadGroupProgressRow.toGroup() = DownloadGroup(
    id = id,
    name = name,
    totalFiles = totalFiles,
    completedFiles = completedFiles,
    failedFiles = failedFiles,
    activeFiles = activeFiles,
    pausedFiles = pausedFiles,
    downloadedBytes = downloadedBytes,
    totalBytes = if (unknownSizes == 0) knownTotalBytes else null,
    fileFractionSum = fileFractionSum,
    createdAt = createdAt,
)
