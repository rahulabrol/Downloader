package com.downloader.core.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.downloader.core.download.model.Download
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.NetworkPolicy

@Entity(
    tableName = "downloads",
    indices = [Index("status"), Index("groupId"), Index("url")],
)
data class DownloadEntity(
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
    val createdAt: Long,
    val updatedAt: Long,
    val completedAt: Long? = null,
)

fun DownloadEntity.toDownload() = Download(
    id = id,
    groupId = groupId,
    url = url,
    fileName = fileName ?: requestedFileName,
    mimeType = mimeType,
    category = category,
    totalBytes = totalBytes,
    downloadedBytes = downloadedBytes,
    status = status,
    errorMessage = errorMessage,
    destinationUri = destinationUri,
    createdAt = createdAt,
    completedAt = completedAt,
)
