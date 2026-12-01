package com.downloader.core.download

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * "Open" must work for every place a finished download can be saved with a file:// URI. Android 9
 * and below save shared-storage files as plain files; before the FileProvider covered them, opening
 * one threw and stopped all status notifications.
 */
@RunWith(AndroidJUnit4::class)
class FileIntentsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Suppress("DEPRECATION") // The public folders are only written to directly on Android 9 and below.
    private val publicRoot = Environment.getExternalStorageDirectory()

    private fun assertOpensThroughProvider(file: File) {
        val intent = FileIntents.view(context, Uri.fromFile(file).toString(), "image/jpeg")
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("content", intent.data?.scheme)
        assertEquals("${context.packageName}.downloader.files", intent.data?.authority)
        assertEquals("image/jpeg", intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test fun appStorage() = assertOpensThroughProvider(File(context.filesDir, "downloads/Images/a.jpg"))

    @Test fun publicFoldersOnOldAndroid() {
        listOf("Pictures", "Movies", "Music", "Download").forEach { dir ->
            assertOpensThroughProvider(File(publicRoot, "$dir/Downloader/a.jpg"))
        }
    }

    @Test fun appExternalFolderWithoutStoragePermission() =
        assertOpensThroughProvider(File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Downloader/a.jpg"))

    @Test fun contentUrisArePassedThrough() {
        val uri = "content://media/external/images/media/42"
        assertEquals(uri, FileIntents.view(context, uri, null).data.toString())
    }
}
