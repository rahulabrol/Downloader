package com.downloader.core.download

import com.downloader.core.download.model.DownloadCategory
import org.junit.Assert.assertEquals
import org.junit.Test

class FileNameResolverTest {

    @Test fun `quoted Content-Disposition name wins over the URL`() {
        assertEquals(
            "Q3 report.pdf",
            FileNameResolver.resolve("https://x.org/dl?id=7", "attachment; filename=\"Q3 report.pdf\"", "application/pdf"),
        )
    }

    @Test fun `RFC 5987 encoded name is decoded and preferred`() {
        assertEquals(
            "naïve.pdf",
            FileNameResolver.resolve("https://x.org/a", "attachment; filename=\"fallback.pdf\"; filename*=UTF-8''na%C3%AFve.pdf"),
        )
    }

    @Test fun `falls back to the decoded last URL segment without the query`() {
        assertEquals("my file.zip", FileNameResolver.resolve("https://x.org/files/my%20file.zip?token=abc#top"))
    }

    @Test fun `adds an extension from the MIME type when the name has none`() {
        // picsum-style URL: /id/237/600/400
        assertEquals("400.jpg", FileNameResolver.resolve("https://picsum.photos/id/237/600/400", mimeType = "image/jpeg"))
    }

    @Test fun `caller's name is used and sanitized`() {
        assertEquals("passwd", FileNameResolver.resolve("https://x.org/a.bin", requestedName = "../../etc/passwd"))
        assertEquals("a_b_.txt", FileNameResolver.resolve("https://x.org/", requestedName = "a:b?.txt"))
    }

    @Test fun `hidden or empty names fall back to download`() {
        assertEquals("htaccess", FileNameResolver.sanitize(".htaccess"))
        assertEquals("download", FileNameResolver.resolve("https://x.org/"))
        assertEquals("download.png", FileNameResolver.resolve("https://x.org/", mimeType = "image/png"))
    }

    @Test fun `very long names are shortened but keep their extension`() {
        val name = FileNameResolver.sanitize("a".repeat(300) + ".mp4")
        assertEquals(120, name.length)
        assertEquals("mp4", name.substringAfterLast('.'))
    }
}

class MimeTypesTest {

    @Test fun `server MIME type wins unless it is generic`() {
        assertEquals("image/png", MimeTypes.resolve("image/png; charset=binary", "x.jpg"))
        assertEquals("application/pdf", MimeTypes.resolve("application/octet-stream", "doc.PDF"))
        assertEquals("application/octet-stream", MimeTypes.resolve("application/octet-stream", "blob"))
        assertEquals("video/mp4", MimeTypes.resolve(null, "clip.mp4"))
    }

    @Test fun `categories follow the MIME type`() {
        assertEquals(DownloadCategory.IMAGE, MimeTypes.categoryFor("image/webp"))
        assertEquals(DownloadCategory.VIDEO, MimeTypes.categoryFor("video/x-matroska"))
        assertEquals(DownloadCategory.AUDIO, MimeTypes.categoryFor("audio/mpeg"))
        assertEquals(DownloadCategory.DOCUMENT, MimeTypes.categoryFor("text/plain; charset=utf-8"))
        assertEquals(
            DownloadCategory.DOCUMENT,
            MimeTypes.categoryFor("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        )
        assertEquals(DownloadCategory.ARCHIVE, MimeTypes.categoryFor("application/zip"))
        assertEquals(DownloadCategory.APK, MimeTypes.categoryFor("application/vnd.android.package-archive"))
        assertEquals(DownloadCategory.OTHER, MimeTypes.categoryFor("application/octet-stream"))
        assertEquals(DownloadCategory.OTHER, MimeTypes.categoryFor(null))
    }

    @Test fun `extension lookups`() {
        assertEquals("jpg", MimeTypes.extensionFor("image/jpeg"))
        assertEquals("mp3", MimeTypes.extensionFor("audio/mpeg"))
        assertEquals("application/zip", MimeTypes.mimeForFileName("archive.ZIP"))
    }
}
