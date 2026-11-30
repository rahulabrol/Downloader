package com.downloader.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.DownloadStatus
import kotlinx.coroutines.flow.Flow

/**
 * Status-changing writes are conditional on the current status, so a late write from a worker
 * that is being stopped can never overwrite a pause or cancel the user just made.
 */
@Dao
interface DownloadDao {

    @Insert
    suspend fun insert(entity: DownloadEntity): Long

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun getById(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id = :id")
    fun observeById(id: Long): Flow<DownloadEntity?>

    @Query("SELECT * FROM downloads ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    /** RUNNING is accepted too: it means the previous worker's process died mid-download. */
    @Query(
        """UPDATE downloads SET status = 'RUNNING', errorMessage = NULL, tempPath = :tempPath,
           updatedAt = :now WHERE id = :id AND status IN ('QUEUED', 'RUNNING')"""
    )
    suspend fun markRunning(id: Long, tempPath: String, now: Long): Int

    @Query(
        """UPDATE downloads SET fileName = :fileName, mimeType = :mimeType, category = :category,
           totalBytes = :totalBytes, etag = :etag, lastModified = :lastModified, updatedAt = :now
           WHERE id = :id AND status = 'RUNNING'"""
    )
    suspend fun updateMetadata(
        id: Long,
        fileName: String,
        mimeType: String?,
        category: DownloadCategory,
        totalBytes: Long,
        etag: String?,
        lastModified: String?,
        now: Long,
    ): Int

    @Query(
        """UPDATE downloads SET downloadedBytes = :downloadedBytes, totalBytes = :totalBytes,
           updatedAt = :now WHERE id = :id AND status = 'RUNNING'"""
    )
    suspend fun updateProgress(id: Long, downloadedBytes: Long, totalBytes: Long, now: Long): Int

    /** PAUSED is accepted too: a pause that lands after the last byte should not lose the file. */
    @Query(
        """UPDATE downloads SET status = 'COMPLETED', destinationUri = :destinationUri,
           fileName = :fileName, downloadedBytes = :totalBytes, totalBytes = :totalBytes,
           tempPath = NULL, errorMessage = NULL, completedAt = :now, updatedAt = :now
           WHERE id = :id AND status IN ('RUNNING', 'PAUSED')"""
    )
    suspend fun markCompleted(id: Long, destinationUri: String, fileName: String, totalBytes: Long, now: Long): Int

    /** A retryable failure: goes back to the queue and keeps its partial bytes. */
    @Query(
        """UPDATE downloads SET status = 'QUEUED', errorMessage = :error, retryCount = retryCount + 1,
           updatedAt = :now WHERE id = :id AND status = 'RUNNING'"""
    )
    suspend fun markRetrying(id: Long, error: String?, now: Long): Int

    @Query(
        """UPDATE downloads SET status = 'FAILED', errorMessage = :error, updatedAt = :now
           WHERE id = :id AND status = 'RUNNING'"""
    )
    suspend fun markFailed(id: Long, error: String?, now: Long): Int

    /** The system stopped the worker (constraints, quota, process death): wait in the queue again. */
    @Query("UPDATE downloads SET status = 'QUEUED', updatedAt = :now WHERE id = :id AND status = 'RUNNING'")
    suspend fun requeueIfRunning(id: Long, now: Long): Int

    /** Moves a download to [to] only when it is currently in one of [from]. Returns rows changed. */
    @Query("UPDATE downloads SET status = :to, updatedAt = :now WHERE id = :id AND status IN (:from)")
    suspend fun transition(id: Long, from: List<DownloadStatus>, to: DownloadStatus, now: Long): Int

    @Query(
        """UPDATE downloads SET status = 'QUEUED', errorMessage = NULL, retryCount = 0, updatedAt = :now
           WHERE id = :id AND status IN ('FAILED', 'CANCELLED')"""
    )
    suspend fun resetForRetry(id: Long, now: Long): Int

    @Query("UPDATE downloads SET tempPath = NULL, downloadedBytes = 0 WHERE id = :id")
    suspend fun clearPartial(id: Long)

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'RUNNING')")
    suspend fun getActive(): List<DownloadEntity>
}
