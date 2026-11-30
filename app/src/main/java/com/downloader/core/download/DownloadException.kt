package com.downloader.core.download

import java.io.IOException

/**
 * A download failure. [retryable] decides between Result.retry() with backoff and FAILED.
 * Extends IOException so it flows through OkHttp/IO code paths naturally.
 */
sealed class DownloadException(message: String, val retryable: Boolean, cause: Throwable? = null) :
    IOException(message, cause) {

    class Http(val code: Int) : DownloadException(
        message = "Server returned $code",
        retryable = code == 408 || code == 429 || code >= 500,
    )

    class Network(cause: Throwable) : DownloadException(
        message = cause.message ?: "Network error",
        retryable = true,
        cause = cause,
    )

    class DiskFull(cause: Throwable? = null) : DownloadException("Not enough storage space", retryable = false, cause)

    /** The server answered in a way we cannot continue from (e.g. a Content-Range for other bytes). */
    class Protocol(message: String) : DownloadException(message, retryable = true)
}
