package com.downloader.core.download

import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** One mutex per download id, held while a worker runs and while a cancel cleans up files. */
@Singleton
class DownloadLocks @Inject constructor() {
    private val locks = ConcurrentHashMap<Long, Mutex>()

    fun of(downloadId: Long): Mutex = locks.getOrPut(downloadId) { Mutex() }
}
