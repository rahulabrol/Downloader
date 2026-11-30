package com.downloader.core.download

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Streams one URL into a `.part` file, resuming from the bytes already on disk when the server
 * allows it. Knows nothing about Room, WorkManager or Android, so it is tested on the JVM with
 * MockWebServer.
 *
 * Resume rules: with N bytes on disk and a stored ETag (or Last-Modified), send
 * `Range: bytes=N-` + `If-Range`. 206 → append. 200 → the file changed or ranges are unsupported,
 * so start over. 416 with N == total → already complete.
 */
class HttpDownloader(
    private val client: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val progressIntervalMillis: Long,
) {
    @Inject
    constructor(client: OkHttpClient) : this(client, Dispatchers.IO, DEFAULT_PROGRESS_INTERVAL_MS)

    data class Spec(
        val url: String,
        val partFile: File,
        val headers: Map<String, String> = emptyMap(),
        /** Validators saved from the previous attempt; without one, partial bytes are discarded. */
        val etag: String? = null,
        val lastModified: String? = null,
    )

    data class ResponseInfo(
        /** URL after redirects; usually the best source for a file name. */
        val finalUrl: String,
        val mimeType: String?,
        val contentDisposition: String?,
        /** -1 when unknown. */
        val totalBytes: Long,
        val etag: String?,
        val lastModified: String?,
        /** Byte offset this attempt continued from (0 for a fresh download). */
        val resumedFrom: Long,
    )

    data class Result(val info: ResponseInfo, val bytesOnDisk: Long)

    suspend fun download(
        spec: Spec,
        onStart: suspend (ResponseInfo) -> Unit = {},
        onProgress: suspend (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): Result = withContext(ioDispatcher) {
        attempt(spec, onStart, onProgress, allowRestart = true)
    }

    private suspend fun attempt(
        spec: Spec,
        onStart: suspend (ResponseInfo) -> Unit,
        onProgress: suspend (Long, Long) -> Unit,
        allowRestart: Boolean,
    ): Result {
        val partFile = spec.partFile
        partFile.parentFile?.mkdirs()
        val onDisk = if (partFile.exists()) partFile.length() else 0L
        val validator = spec.etag ?: spec.lastModified
        val resumeFrom = if (onDisk > 0 && validator != null) onDisk else 0L

        val request = Request.Builder()
            .url(spec.url)
            .apply {
                spec.headers.forEach { (name, value) -> header(name, value) }
                // Byte offsets only make sense on the raw body, so turn off transparent gzip.
                header("Accept-Encoding", "identity")
                if (resumeFrom > 0) {
                    header("Range", "bytes=$resumeFrom-")
                    header("If-Range", validator!!)
                }
            }
            .build()

        val call = client.newCall(request)
        return coroutineScope {
            // Blocking socket reads ignore coroutine cancellation; cancelling the call unblocks them.
            val canceller = launch {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                val response = try {
                    call.execute()
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    throw DownloadException.Network(e)
                }
                response.use { handle(it, spec, onDisk, resumeFrom, onStart, onProgress, allowRestart) }
            } finally {
                canceller.cancel()
            }
        }
    }

    private suspend fun handle(
        response: Response,
        spec: Spec,
        onDisk: Long,
        resumeFrom: Long,
        onStart: suspend (ResponseInfo) -> Unit,
        onProgress: suspend (Long, Long) -> Unit,
        allowRestart: Boolean,
    ): Result {
        val partFile = spec.partFile

        if (response.code == 416 && resumeFrom > 0) {
            val total = parseContentRangeTotal(response.header("Content-Range"))
            if (total != null && total == onDisk) {
                val info = info(response, spec, totalBytes = total, resumedFrom = onDisk)
                onStart(info)
                onProgress(onDisk, total)
                return Result(info, onDisk)
            }
            // Our bytes do not match the file any more: start over once, right away.
            partFile.delete()
            if (allowRestart) return attempt(spec.copy(etag = null, lastModified = null), onStart, onProgress, false)
            throw DownloadException.Http(416)
        }
        if (!response.isSuccessful) throw DownloadException.Http(response.code)

        val body = response.body
        val append = response.code == 206
        val total: Long
        if (append) {
            val contentRange = response.header("Content-Range")
            val start = parseContentRangeStart(contentRange)
            if (start != resumeFrom) {
                partFile.delete()
                throw DownloadException.Protocol("Server sent bytes from $start, expected $resumeFrom")
            }
            total = parseContentRangeTotal(contentRange)
                ?: body.contentLength().takeIf { it >= 0 }?.let { it + resumeFrom }
                ?: -1L
        } else {
            total = body.contentLength()
        }

        val info = info(response, spec, totalBytes = total, resumedFrom = if (append) resumeFrom else 0L)
        onStart(info)

        var downloaded = if (append) resumeFrom else 0L
        onProgress(downloaded, total)
        var lastReport = System.nanoTime()
        val intervalNanos = progressIntervalMillis * 1_000_000

        FileOutputStream(partFile, append).use { out ->
            val source = body.byteStream()
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = try {
                    source.read(buffer)
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    throw DownloadException.Network(e)
                }
                if (read == -1) break
                try {
                    out.write(buffer, 0, read)
                } catch (e: IOException) {
                    throw if (e.isDiskFull()) DownloadException.DiskFull(cause = e) else e
                }
                downloaded += read
                val now = System.nanoTime()
                if (now - lastReport >= intervalNanos) {
                    onProgress(downloaded, total)
                    lastReport = now
                }
            }
        }

        if (total >= 0 && downloaded != total) {
            throw DownloadException.Protocol("Connection closed after $downloaded of $total bytes")
        }
        onProgress(downloaded, total)
        return Result(info, downloaded)
    }

    private fun info(response: Response, spec: Spec, totalBytes: Long, resumedFrom: Long) = ResponseInfo(
        finalUrl = response.request.url.toString(),
        mimeType = response.header("Content-Type"),
        contentDisposition = response.header("Content-Disposition"),
        totalBytes = totalBytes,
        etag = response.header("ETag") ?: spec.etag,
        lastModified = response.header("Last-Modified") ?: spec.lastModified,
        resumedFrom = resumedFrom,
    )

    private fun IOException.isDiskFull(): Boolean = message?.let { "ENOSPC" in it || "No space left" in it } == true

    companion object {
        const val DEFAULT_PROGRESS_INTERVAL_MS = 250L
        private const val BUFFER_SIZE = 64 * 1024

        private val contentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""")
        private val unsatisfiedRangeRegex = Regex("""bytes\s+\*/(\d+)""")

        /** "bytes 100-199/1000" → 100 */
        internal fun parseContentRangeStart(header: String?): Long? =
            header?.let { contentRangeRegex.find(it) }?.groupValues?.get(1)?.toLongOrNull()

        // "bytes 100-199/1000" → 1000. Also reads the 416 form, where the range part is "*".
        // An unknown total ("/" followed by "*") → null.
        internal fun parseContentRangeTotal(header: String?): Long? {
            if (header == null) return null
            contentRangeRegex.find(header)?.let { return it.groupValues[3].toLongOrNull() }
            return unsatisfiedRangeRegex.find(header)?.groupValues?.get(1)?.toLongOrNull()
        }
    }
}
