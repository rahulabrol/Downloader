package com.downloader.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        DownloaderDatabase::class.java,
    )

    @Test fun v1RowsSurviveAndGetTheDefaultSaveLocation() {
        helper.createDatabase(TEST_DB, 1).apply {
            execSQL(
                """INSERT INTO downloads (url, category, totalBytes, downloadedBytes, status, retryCount,
                   headers, networkPolicy, priority, createdAt, updatedAt)
                   VALUES ('https://x.org/a.pdf', 'DOCUMENT', 100, 40, 'PAUSED', 0, '{}', 'ANY', 0, 1, 1)""",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true)

        db.query("SELECT url, status, downloadedBytes, saveLocation, folderUri FROM downloads").use { c ->
            c.moveToFirst()
            assertEquals("https://x.org/a.pdf", c.getString(0))
            assertEquals("PAUSED", c.getString(1))
            assertEquals(40L, c.getLong(2))
            assertEquals("BY_FILE_TYPE", c.getString(3))
            assertEquals(true, c.isNull(4))
        }
    }

    @Test fun v2ToV3AddsGroupsAndTheDispatchedFlag() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL(
                """INSERT INTO downloads (url, category, totalBytes, downloadedBytes, status, retryCount,
                   headers, networkPolicy, priority, saveLocation, createdAt, updatedAt)
                   VALUES ('https://x.org/a.pdf', 'DOCUMENT', 100, 40, 'QUEUED', 0, '{}', 'ANY', 0, 'DOWNLOADS', 1, 1)""",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true)

        db.query("SELECT saveLocation, dispatched FROM downloads").use { c ->
            c.moveToFirst()
            assertEquals("DOWNLOADS", c.getString(0))
            assertEquals(0, c.getInt(1))
        }
        db.execSQL("INSERT INTO download_groups (name, createdAt) VALUES ('Trip', 1)")
    }

    @Test fun v3ToV4AddsTheSpeedColumn() {
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL(
                """INSERT INTO downloads (url, category, totalBytes, downloadedBytes, status, retryCount,
                   headers, networkPolicy, priority, saveLocation, dispatched, createdAt, updatedAt)
                   VALUES ('https://x.org/a.pdf', 'DOCUMENT', 100, 40, 'RUNNING', 0, '{}', 'ANY', 0, 'BY_FILE_TYPE', 1, 1, 1)""",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true)

        db.query("SELECT status, dispatched, bytesPerSecond FROM downloads").use { c ->
            c.moveToFirst()
            assertEquals("RUNNING", c.getString(0))
            assertEquals(1, c.getInt(1))
            assertEquals(true, c.isNull(2))
        }
    }

    private companion object {
        const val TEST_DB = "migration-test"
    }
}
