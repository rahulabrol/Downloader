package com.downloader.core.download

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpDownloaderTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var partFile: File
    private val downloader = HttpDownloader(OkHttpClient(), Dispatchers.IO, progressIntervalMillis = 0)
    private val content = ByteArray(1000) { (it % 251).toByte() }

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        partFile = File(tmp.root, "parts/1.part")
    }

    @After fun tearDown() = server.close()

    private fun url() = server.url("/files/report.pdf").toString()

    private fun body(bytes: ByteArray) = Buffer().write(bytes)

    @Test fun `fresh download writes every byte and reports response metadata`() = runBlocking {
        server.enqueue(
            MockResponse.Builder()
                .addHeader("Content-Type", "application/pdf")
                .addHeader("Content-Disposition", "attachment; filename=\"Q3 report.pdf\"")
                .addHeader("ETag", "\"v1\"")
                .body(body(content))
                .build(),
        )
        val progress = mutableListOf<Pair<Long, Long>>()

        val result = downloader.download(HttpDownloader.Spec(url(), partFile), onProgress = { d, t -> progress += d to t })

        assertArrayEquals(content, partFile.readBytes())
        assertEquals(1000L, result.bytesOnDisk)
        assertEquals(1000L, result.info.totalBytes)
        assertEquals("application/pdf", result.info.mimeType)
        assertEquals("\"v1\"", result.info.etag)
        assertEquals(0L, result.info.resumedFrom)
        assertEquals(0L to 1000L, progress.first())
        assertEquals(1000L to 1000L, progress.last())
        assertNull(server.takeRequest().headers["Range"])
    }

    @Test fun `resumes with Range and If-Range and appends a 206 body`() = runBlocking {
        partFile.parentFile!!.mkdirs()
        partFile.writeBytes(content.copyOfRange(0, 400))
        server.enqueue(
            MockResponse.Builder()
                .code(206)
                .addHeader("Content-Range", "bytes 400-999/1000")
                .body(body(content.copyOfRange(400, 1000)))
                .build(),
        )

        val result = downloader.download(HttpDownloader.Spec(url(), partFile, etag = "\"v1\""))

        val request = server.takeRequest()
        assertEquals("bytes=400-", request.headers["Range"])
        assertEquals("\"v1\"", request.headers["If-Range"])
        assertEquals("identity", request.headers["Accept-Encoding"])
        assertArrayEquals(content, partFile.readBytes())
        assertEquals(400L, result.info.resumedFrom)
        assertEquals(1000L, result.info.totalBytes)
    }

    @Test fun `a 200 answer to a resume replaces the partial bytes`() = runBlocking {
        partFile.parentFile!!.mkdirs()
        partFile.writeBytes(ByteArray(400) { 7 })
        server.enqueue(MockResponse.Builder().body(body(content)).build())

        val result = downloader.download(HttpDownloader.Spec(url(), partFile, etag = "\"old\""))

        assertArrayEquals(content, partFile.readBytes())
        assertEquals(0L, result.info.resumedFrom)
    }

    @Test fun `partial bytes without a validator are discarded`() = runBlocking {
        partFile.parentFile!!.mkdirs()
        partFile.writeBytes(ByteArray(400) { 7 })
        server.enqueue(MockResponse.Builder().body(body(content)).build())

        downloader.download(HttpDownloader.Spec(url(), partFile))

        assertNull(server.takeRequest().headers["Range"])
        assertArrayEquals(content, partFile.readBytes())
    }

    @Test fun `416 when every byte is already on disk counts as complete`() = runBlocking {
        partFile.parentFile!!.mkdirs()
        partFile.writeBytes(content)
        server.enqueue(MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */1000").build())

        val result = downloader.download(HttpDownloader.Spec(url(), partFile, etag = "\"v1\""))

        assertEquals(1000L, result.bytesOnDisk)
        assertArrayEquals(content, partFile.readBytes())
        assertEquals(1, server.requestCount)
    }

    @Test fun `416 for bytes that do not match restarts once from zero`() = runBlocking {
        partFile.parentFile!!.mkdirs()
        partFile.writeBytes(ByteArray(1500) { 7 })
        server.enqueue(MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */1000").build())
        server.enqueue(MockResponse.Builder().body(body(content)).build())

        downloader.download(HttpDownloader.Spec(url(), partFile, etag = "\"v1\""))

        server.takeRequest()
        assertNull(server.takeRequest().headers["Range"])
        assertArrayEquals(content, partFile.readBytes())
    }

    @Test fun `404 is a fatal error and 503 is retryable`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).build())
        server.enqueue(MockResponse.Builder().code(503).build())

        val notFound = expectDownloadException { downloader.download(HttpDownloader.Spec(url(), partFile)) }
        val unavailable = expectDownloadException { downloader.download(HttpDownloader.Spec(url(), partFile)) }

        assertTrue(notFound is DownloadException.Http && notFound.code == 404)
        assertFalse(notFound.retryable)
        assertTrue(unavailable.retryable)
    }

    @Test fun `206 for the wrong offset is rejected and the partial file dropped`() = runBlocking {
        partFile.parentFile!!.mkdirs()
        partFile.writeBytes(content.copyOfRange(0, 400))
        server.enqueue(
            MockResponse.Builder()
                .code(206)
                .addHeader("Content-Range", "bytes 0-999/1000")
                .body(body(content))
                .build(),
        )

        val error = expectDownloadException { downloader.download(HttpDownloader.Spec(url(), partFile, etag = "\"v1\"")) }

        assertTrue(error is DownloadException.Protocol)
        assertFalse(partFile.exists())
    }

    @Test fun `cancelling stops mid-stream and keeps the bytes for a later resume`() = runBlocking {
        val big = ByteArray(256 * 1024) { 1 }
        server.enqueue(
            MockResponse.Builder()
                .body(body(big))
                .throttleBody(16 * 1024, 100, TimeUnit.MILLISECONDS)
                .build(),
        )
        val firstBytes = CompletableDeferred<Unit>()

        val job = async(Dispatchers.IO) {
            downloader.download(HttpDownloader.Spec(url(), partFile), onProgress = { d, _ -> if (d > 0) firstBytes.complete(Unit) })
        }
        firstBytes.await()
        job.cancel()
        try {
            job.await()
            fail("Expected cancellation")
        } catch (expected: CancellationException) {
        }

        val kept = partFile.length()
        assertTrue("kept $kept bytes", kept > 0 && kept < big.size)
    }

    @Test fun `parses Content-Range headers`() {
        assertEquals(100L, HttpDownloader.parseContentRangeStart("bytes 100-199/1000"))
        assertEquals(1000L, HttpDownloader.parseContentRangeTotal("bytes 100-199/1000"))
        assertEquals(1000L, HttpDownloader.parseContentRangeTotal("bytes */1000"))
        assertNull(HttpDownloader.parseContentRangeTotal("bytes 100-199/*"))
        assertNull(HttpDownloader.parseContentRangeStart(null))
    }

    private suspend fun expectDownloadException(block: suspend () -> Unit): DownloadException {
        try {
            block()
        } catch (e: DownloadException) {
            return e
        }
        throw AssertionError("Expected a DownloadException")
    }
}
