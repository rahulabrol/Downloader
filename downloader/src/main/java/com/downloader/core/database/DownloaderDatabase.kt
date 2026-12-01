package com.downloader.core.database

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import kotlinx.serialization.json.Json

@Database(
    entities = [DownloadEntity::class, DownloadGroupEntity::class],
    version = 4,
    exportSchema = true,
    autoMigrations = [
        // v2: saveLocation + folderUri (Phase 2 storage destinations).
        AutoMigration(from = 1, to = 2),
        // v3: download_groups table + dispatched flag (Phase 3 batches and scheduler).
        AutoMigration(from = 2, to = 3),
        // v4: bytesPerSecond (Phase 5 speed and time left in the list).
        AutoMigration(from = 3, to = 4),
    ],
)
@TypeConverters(Converters::class)
internal abstract class DownloaderDatabase : RoomDatabase() {
    abstract fun downloadDao(): DownloadDao

    companion object {
        const val NAME = "downloader.db"
    }
}

/** Enums are stored by name through Room's built-in support; only the header map needs help. */
internal class Converters {
    @TypeConverter
    fun headersToJson(headers: Map<String, String>): String = Json.encodeToString(headers)

    @TypeConverter
    fun jsonToHeaders(json: String): Map<String, String> = if (json.isBlank()) emptyMap() else Json.decodeFromString(json)
}
