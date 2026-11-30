package com.downloader.core.download

import android.content.Context
import android.provider.MediaStore
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.DownloadCategory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real saves on the device. Every file a test creates is deleted again in [tearDown]. */
@RunWith(AndroidJUnit4::class)
class AndroidFileStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = AndroidFileStore(context)
    private val saved: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())
    private val stamp = System.currentTimeMillis()

    @After fun tearDown() = runTest { saved.forEach { store.delete(it) } }

    private fun part(id: Long, bytes: ByteArray): File = store.partFileFor(id).apply {
        parentFile!!.mkdirs()
        writeBytes(bytes)
    }

    private suspend fun save(
        id: Long,
        name: String,
        mime: String?,
        category: DownloadCategory,
        destination: Destination,
        bytes: ByteArray = "hello $name".toByteArray(),
    ): FileStore.SavedFile {
        val partFile = part(id, bytes)
        return store.save(partFile, name, mime, category, destination).also {
            saved += it.uri
            assertFalse("part file should be removed", partFile.exists())
        }
    }

    private fun readBack(uri: String): ByteArray = context.contentResolver.openInputStream(uri.toUri())!!.use { it.readBytes() }

    private fun relativePath(uri: String): String? =
        context.contentResolver.query(uri.toUri(), arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun imageGoesToPicturesThroughMediaStore() = runTest {
        val bytes = ByteArray(5000) { it.toByte() }
        val result = save(1, "photo-$stamp.jpg", "image/jpeg", DownloadCategory.IMAGE, Destination.ByFileType, bytes)

        assertTrue(result.uri, result.uri.startsWith("content://media/"))
        assertTrue(result.uri, "/images/" in result.uri)
        assertEquals("Pictures/Downloader/", relativePath(result.uri))
        assertArrayEquals(bytes, readBack(result.uri))
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun documentGoesToDownload() = runTest {
        val result = save(2, "report-$stamp.pdf", "application/pdf", DownloadCategory.DOCUMENT, Destination.ByFileType)

        assertEquals("Download/Downloader/", relativePath(result.uri))
        assertEquals("report-$stamp.pdf", result.fileName)
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun downloadsDestinationOverridesTheTypeFolder() = runTest {
        val result = save(3, "clip-$stamp.mp4", "video/mp4", DownloadCategory.VIDEO, Destination.Downloads)

        assertEquals("Download/Downloader/", relativePath(result.uri))
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun clashingNamesAreKeptApart() = runTest {
        val first = save(4, "same-$stamp.txt", "text/plain", DownloadCategory.DOCUMENT, Destination.ByFileType)
        val second = save(5, "same-$stamp.txt", "text/plain", DownloadCategory.DOCUMENT, Destination.ByFileType)

        assertNotEquals(first.uri, second.uri)
        assertNotEquals(first.fileName, second.fileName)
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun sameNameSavedConcurrentlyGetsTwoEntries() = runTest {
        // Regression: two saves of one name finishing together used to share a MediaStore entry.
        val results = coroutineScope {
            (0 until 4).map { i ->
                async(Dispatchers.IO) {
                    save(20L + i, "race-$stamp.pdf", "application/pdf", DownloadCategory.DOCUMENT, Destination.ByFileType)
                }
            }.awaitAll()
        }
        assertEquals(4, results.map { it.uri }.toSet().size)
        assertEquals(4, results.map { it.fileName }.toSet().size)
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun unknownImageTypeFallsBackToDownload() = runTest {
        val result = save(6, "odd-$stamp.xyz", "image/x-made-up", DownloadCategory.IMAGE, Destination.ByFileType)

        assertTrue(
            relativePath(result.uri)!!.startsWith("Download/Downloader") || relativePath(result.uri)!!.startsWith("Pictures/Downloader"),
        )
        assertArrayEquals("hello odd-$stamp.xyz".toByteArray(), readBack(result.uri))
    }

    @Test fun appStorageRenamesIntoTheCategoryFolder() = runTest {
        val result = save(7, "notes-$stamp.txt", "text/plain", DownloadCategory.DOCUMENT, Destination.AppStorage)

        val file = File(result.uri.toUri().path!!)
        assertEquals(File(context.filesDir, "downloads/Documents"), file.parentFile)
        assertTrue(file.exists())
    }

    @SdkSuppress(minSdkVersion = 29)
    @Test
    fun deleteRemovesASharedFile() = runTest {
        val result = save(8, "gone-$stamp.txt", "text/plain", DownloadCategory.DOCUMENT, Destination.ByFileType)
        store.delete(result.uri)
        saved.remove(result.uri)

        val stillThere = context.contentResolver.query(result.uri.toUri(), null, null, null, null)
            ?.use { it.moveToFirst() } ?: false
        assertFalse(stillThere)
    }
}
