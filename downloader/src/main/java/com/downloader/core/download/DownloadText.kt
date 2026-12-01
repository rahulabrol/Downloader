package com.downloader.core.download

import java.util.Locale

/** Sizes, speeds and times as the notifications show them; apps can use it for their own UI. */
public object DownloadText {

    /** "62% · 312 MB of 504 MB · 8.1 MB/s · 24 s left", dropping the parts that are unknown. */
    public fun progress(downloaded: Long, total: Long, bytesPerSecond: Double?, secondsLeft: Long?): String {
        val parts = mutableListOf<String>()
        if (total > 0) {
            parts += "${percent(downloaded, total)}%"
            parts += "${formatBytes(downloaded)} of ${formatBytes(total)}"
        } else {
            parts += formatBytes(downloaded)
        }
        bytesPerSecond?.takeIf { it >= 1 }?.let { parts += "${formatBytes(it.toLong())}/s" }
        secondsLeft?.let { parts += "${formatDuration(it)} left" }
        return parts.joinToString(" · ")
    }

    public fun percent(downloaded: Long, total: Long): Int = if (total <= 0) 0 else ((downloaded * 100) / total).toInt().coerceIn(0, 100)

    public fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB", "TB")
        var value = bytes / 1024.0
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        val pattern = if (value >= 100) "%.0f %s" else "%.1f %s"
        return String.format(Locale.US, pattern, value, units[unit])
    }

    /** 42 → "42 s", 125 → "2 min", 7260 → "2 h 1 min". */
    public fun formatDuration(seconds: Long): String = when {
        seconds < 60 -> "$seconds s"

        seconds < 3600 -> "${(seconds + 30) / 60} min"

        else -> {
            val minutes = (seconds % 3600) / 60
            if (minutes == 0L) "${seconds / 3600} h" else "${seconds / 3600} h $minutes min"
        }
    }
}
