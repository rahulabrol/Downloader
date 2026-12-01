package com.downloader.core.download

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex

/** One mutex per download id, held while a worker runs and while a cancel cleans up files. */
internal class DownloadLocks {
    private val locks = ConcurrentHashMap<Long, Mutex>()

    fun of(downloadId: Long): Mutex = locks.getOrPut(downloadId) { Mutex() }
}
