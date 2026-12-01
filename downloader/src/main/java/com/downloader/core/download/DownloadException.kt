package com.downloader.core.download

import java.io.IOException

/**
 * A download failure. [retryable] decides between Result.retry() with backoff and FAILED.
 * Extends IOException so it flows through OkHttp/IO code paths naturally.
 */
internal sealed class DownloadException(message: String, val retryable: Boolean, cause: Throwable? = null) : IOException(message, cause) {

    class Http(val code: Int) :
        DownloadException(
            message = "Server returned $code",
            retryable = code == 408 || code == 429 || code >= 500,
        )

    class Network(cause: Throwable) :
        DownloadException(
            message = cause.message ?: "Network error",
            retryable = true,
            cause = cause,
        )

    class DiskFull(message: String = "Not enough storage space", cause: Throwable? = null) :
        DownloadException(message, retryable = false, cause)

    /** The chosen folder was deleted or its access revoked. */
    class FolderUnavailable(cause: Throwable? = null) :
        DownloadException(
            message = "Can't save to the chosen folder. Pick it again under Save to.",
            retryable = false,
            cause = cause,
        )

    /** The server answered in a way we cannot continue from (e.g. a Content-Range for other bytes). */
    class Protocol(message: String) : DownloadException(message, retryable = true)
}
