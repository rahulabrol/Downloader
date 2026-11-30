package com.downloader.core.download

import com.downloader.core.download.model.Destination
import com.downloader.core.download.model.DownloadCategory
import com.downloader.core.download.model.SaveLocation
import com.downloader.core.download.model.destinationOf
import com.downloader.core.download.model.toSaveLocation
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaTargetTest {

    @Test fun `by file type sorts into the matching shared folder`() {
        assertEquals(
            MediaTarget(MediaTarget.Collection.IMAGES, "Pictures/Downloader"),
            MediaTarget.of(DownloadCategory.IMAGE, Destination.ByFileType),
        )
        assertEquals(
            MediaTarget(MediaTarget.Collection.VIDEO, "Movies/Downloader"),
            MediaTarget.of(DownloadCategory.VIDEO, Destination.ByFileType),
        )
        assertEquals(
            MediaTarget(MediaTarget.Collection.AUDIO, "Music/Downloader"),
            MediaTarget.of(DownloadCategory.AUDIO, Destination.ByFileType),
        )
        for (category in listOf(DownloadCategory.DOCUMENT, DownloadCategory.ARCHIVE, DownloadCategory.APK, DownloadCategory.OTHER)) {
            assertEquals(
                MediaTarget(MediaTarget.Collection.DOWNLOADS, "Download/Downloader"),
                MediaTarget.of(category, Destination.ByFileType),
            )
        }
    }

    @Test fun `downloads destination puts every type in Download`() {
        for (category in DownloadCategory.entries) {
            assertEquals(
                MediaTarget(MediaTarget.Collection.DOWNLOADS, "Download/Downloader"),
                MediaTarget.of(category, Destination.Downloads),
            )
        }
    }

    @Test fun `destinations round-trip through their stored form`() {
        val all = listOf(
            Destination.ByFileType,
            Destination.Downloads,
            Destination.AppStorage,
            Destination.Folder("content://com.android.externalstorage.documents/tree/primary%3ADocs"),
        )
        for (destination in all) {
            val (location, uri) = destination.toSaveLocation()
            assertEquals(destination, destinationOf(location, uri))
        }
        // A folder row that lost its URI falls back to the default rather than crashing.
        assertEquals(Destination.ByFileType, destinationOf(SaveLocation.CUSTOM_FOLDER, null))
    }
}

class UniqueFileTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun `numbers clashing names and keeps the extension`() {
        val taken = setOf("a.pdf", "a (1).pdf", "README")
        assertEquals("b.pdf", AndroidFileStore.nextFreeName("b.pdf") { it in taken })
        assertEquals("a (2).pdf", AndroidFileStore.nextFreeName("a.pdf") { it in taken })
        assertEquals("README (1)", AndroidFileStore.nextFreeName("README") { it in taken })
    }

    @Test fun `reserving creates distinct files for the same name`() {
        val dir = tmp.root
        val first = AndroidFileStore.reserveUniqueFile(dir, "a.pdf")
        val second = AndroidFileStore.reserveUniqueFile(dir, "a.pdf")
        val third = AndroidFileStore.reserveUniqueFile(dir, "a.pdf")
        assertEquals(listOf("a.pdf", "a (1).pdf", "a (2).pdf"), listOf(first.name, second.name, third.name))
        assertEquals(true, first.exists() && second.exists() && third.exists())
    }
}
