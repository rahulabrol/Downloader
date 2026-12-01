package com.downloader.core.download

/**
 * Smoothed download speed and time left. Samples closer together than [minSampleNanos] are
 * folded into the next one, so bursty reads do not make the speed jump around.
 */
internal class TransferRateMeter(
    private val minSampleNanos: Long = 500_000_000,
    /** Weight of the newest sample in the moving average (0..1). */
    private val smoothing: Double = 0.3,
) {
    private var lastBytes = -1L
    private var lastNanos = 0L

    /** Bytes per second, or null until two samples have been seen. */
    var bytesPerSecond: Double? = null
        private set

    fun update(downloadedBytes: Long, nowNanos: Long) {
        if (lastBytes < 0 || downloadedBytes < lastBytes) {
            // First sample, or the download restarted from zero.
            lastBytes = downloadedBytes
            lastNanos = nowNanos
            bytesPerSecond = null
            return
        }
        val elapsed = nowNanos - lastNanos
        if (elapsed < minSampleNanos) return
        val instant = (downloadedBytes - lastBytes) * 1_000_000_000.0 / elapsed
        bytesPerSecond = bytesPerSecond?.let { it + smoothing * (instant - it) } ?: instant
        lastBytes = downloadedBytes
        lastNanos = nowNanos
    }

    /** Seconds left, or null when the total or the speed is unknown. */
    fun secondsLeft(downloadedBytes: Long, totalBytes: Long): Long? {
        val rate = bytesPerSecond ?: return null
        if (totalBytes <= 0 || rate < 1.0) return null
        return ((totalBytes - downloadedBytes).coerceAtLeast(0) / rate).toLong()
    }
}
