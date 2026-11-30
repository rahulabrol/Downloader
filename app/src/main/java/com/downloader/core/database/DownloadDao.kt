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
 *
 * `dispatched` marks rows the scheduler has given a slot. Every move out of QUEUED/RUNNING clears
 * it, which frees the slot.
 */
@Dao
interface DownloadDao {

    @Insert
    suspend fun insert(entity: DownloadEntity): Long

    @Insert
    suspend fun insertAll(entities: List<DownloadEntity>): List<Long>

    @Insert
    suspend fun insertGroup(group: DownloadGroupEntity): Long

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun getById(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id = :id")
    fun observeById(id: Long): Flow<DownloadEntity?>

    @Query("SELECT * FROM downloads ORDER BY createdAt DESC, id DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    // --- Worker writes ---

    /** RUNNING is accepted too: it means the previous worker's process died mid-download. */
    @Query(
        """UPDATE downloads SET status = 'RUNNING', errorMessage = NULL, tempPath = :tempPath,
           updatedAt = :now WHERE id = :id AND status IN ('QUEUED', 'RUNNING') AND dispatched = 1"""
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
           bytesPerSecond = :bytesPerSecond, updatedAt = :now WHERE id = :id AND status = 'RUNNING'"""
    )
    suspend fun updateProgress(
        id: Long,
        downloadedBytes: Long,
        totalBytes: Long,
        now: Long,
        bytesPerSecond: Double? = null,
    ): Int

    /** PAUSED is accepted too: a pause that lands after the last byte should not lose the file. */
    @Query(
        """UPDATE downloads SET status = 'COMPLETED', destinationUri = :destinationUri,
           fileName = :fileName, downloadedBytes = :totalBytes, totalBytes = :totalBytes,
           tempPath = NULL, errorMessage = NULL, dispatched = 0, completedAt = :now, updatedAt = :now
           WHERE id = :id AND status IN ('RUNNING', 'PAUSED')"""
    )
    suspend fun markCompleted(id: Long, destinationUri: String, fileName: String, totalBytes: Long, now: Long): Int

    /** A retryable failure: back to the queue, keeping its slot and partial bytes while WorkManager backs off. */
    @Query(
        """UPDATE downloads SET status = 'QUEUED', errorMessage = :error, retryCount = retryCount + 1,
           updatedAt = :now WHERE id = :id AND status = 'RUNNING'"""
    )
    suspend fun markRetrying(id: Long, error: String?, now: Long): Int

    @Query(
        """UPDATE downloads SET status = 'FAILED', errorMessage = :error, dispatched = 0, updatedAt = :now
           WHERE id = :id AND status = 'RUNNING'"""
    )
    suspend fun markFailed(id: Long, error: String?, now: Long): Int

    /** The system stopped the worker (constraints, quota): wait for the rescheduled run, keeping the slot. */
    @Query("UPDATE downloads SET status = 'QUEUED', updatedAt = :now WHERE id = :id AND status = 'RUNNING'")
    suspend fun requeueIfRunning(id: Long, now: Long): Int

    // --- User actions on one download ---

    /** Moves a download to [to] (never RUNNING) when it is currently in one of [from]. Frees its slot. */
    @Query("UPDATE downloads SET status = :to, dispatched = 0, updatedAt = :now WHERE id = :id AND status IN (:from)")
    suspend fun transition(id: Long, from: List<DownloadStatus>, to: DownloadStatus, now: Long): Int

    @Query(
        """UPDATE downloads SET status = 'QUEUED', errorMessage = NULL, retryCount = 0, dispatched = 0,
           updatedAt = :now WHERE id = :id AND status IN ('FAILED', 'CANCELLED')"""
    )
    suspend fun resetForRetry(id: Long, now: Long): Int

    @Query("UPDATE downloads SET tempPath = NULL, downloadedBytes = 0 WHERE id = :id")
    suspend fun clearPartial(id: Long)

    /** Removes rows from the list. Only for downloads that are not queued or running. */
    @Query("DELETE FROM downloads WHERE id IN (:ids) AND status NOT IN ('QUEUED', 'RUNNING')")
    suspend fun delete(ids: List<Long>): Int

    @Query("SELECT * FROM downloads WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<DownloadEntity>

    @Query("DELETE FROM download_groups WHERE id NOT IN (SELECT DISTINCT groupId FROM downloads WHERE groupId IS NOT NULL)")
    suspend fun deleteEmptyGroups(): Int

    // --- Scheduler ---

    /** Rows holding a slot. */
    @Query("SELECT * FROM downloads WHERE dispatched = 1 AND status IN ('QUEUED', 'RUNNING')")
    suspend fun getDispatchedActive(): List<DownloadEntity>

    /** Rows waiting for a slot, in the order they should get one. */
    @Query(
        """SELECT * FROM downloads WHERE dispatched = 0 AND status = 'QUEUED'
           ORDER BY priority DESC, createdAt ASC, id ASC"""
    )
    suspend fun getWaiting(): List<DownloadEntity>

    @Query("UPDATE downloads SET dispatched = 1, updatedAt = :now WHERE id = :id AND status = 'QUEUED' AND dispatched = 0")
    suspend fun markDispatched(id: Long, now: Long): Int

    /** Takes a slot back (e.g. a Wi-Fi-only download after Wi-Fi was lost). */
    @Query(
        """UPDATE downloads SET dispatched = 0, status = 'QUEUED', updatedAt = :now
           WHERE id = :id AND status IN ('QUEUED', 'RUNNING')"""
    )
    suspend fun undispatch(id: Long, now: Long): Int

    /** RUNNING rows without a slot (e.g. left over from before the scheduler existed) go back in the queue. */
    @Query("UPDATE downloads SET status = 'QUEUED', updatedAt = :now WHERE status = 'RUNNING' AND dispatched = 0")
    suspend fun requeueOrphans(now: Long): Int

    // --- Groups ---

    @Query("SELECT id FROM downloads WHERE groupId = :groupId AND status IN (:statuses)")
    suspend fun idsInGroup(groupId: Long, statuses: List<DownloadStatus>): List<Long>

    @Query(
        """UPDATE downloads SET status = :to, dispatched = 0, updatedAt = :now
           WHERE groupId = :groupId AND status IN (:from)"""
    )
    suspend fun transitionGroup(groupId: Long, from: List<DownloadStatus>, to: DownloadStatus, now: Long): Int

    @Query(
        """UPDATE downloads SET status = 'QUEUED', errorMessage = NULL, retryCount = 0, dispatched = 0,
           updatedAt = :now WHERE groupId = :groupId AND status = 'FAILED'"""
    )
    suspend fun retryFailedInGroup(groupId: Long, now: Long): Int

    @Query("$GROUP_PROGRESS WHERE g.id = :groupId GROUP BY g.id")
    fun observeGroup(groupId: Long): Flow<DownloadGroupProgressRow?>

    @Query("$GROUP_PROGRESS GROUP BY g.id ORDER BY g.createdAt DESC, g.id DESC")
    fun observeGroups(): Flow<List<DownloadGroupProgressRow>>

    companion object {
        /** Cancelled files drop out of a batch's counts. */
        private const val GROUP_PROGRESS = """
            SELECT g.id AS id, g.name AS name, g.createdAt AS createdAt,
                COUNT(d.id) AS totalFiles,
                COALESCE(SUM(d.status = 'COMPLETED'), 0) AS completedFiles,
                COALESCE(SUM(d.status = 'FAILED'), 0) AS failedFiles,
                COALESCE(SUM(d.status IN ('QUEUED', 'RUNNING')), 0) AS activeFiles,
                COALESCE(SUM(d.status = 'PAUSED'), 0) AS pausedFiles,
                COALESCE(SUM(d.downloadedBytes), 0) AS downloadedBytes,
                COALESCE(SUM(CASE WHEN d.totalBytes > 0 THEN d.totalBytes ELSE 0 END), 0) AS knownTotalBytes,
                COALESCE(SUM(d.totalBytes <= 0 AND d.status != 'COMPLETED'), 0) AS unknownSizes,
                COALESCE(SUM(CASE WHEN d.status = 'COMPLETED' THEN 1.0
                    WHEN d.totalBytes > 0 THEN d.downloadedBytes * 1.0 / d.totalBytes ELSE 0 END), 0) AS fileFractionSum
            FROM download_groups g
            LEFT JOIN downloads d ON d.groupId = g.id AND d.status != 'CANCELLED'"""
    }
}
