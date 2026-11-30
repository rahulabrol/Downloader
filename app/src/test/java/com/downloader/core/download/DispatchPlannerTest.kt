package com.downloader.core.download

import com.downloader.core.database.DownloadEntity
import com.downloader.core.download.model.DownloadStatus
import com.downloader.core.download.model.NetworkPolicy
import com.downloader.core.download.model.SchedulingConfig
import org.junit.Assert.assertEquals
import org.junit.Test

class DispatchPlannerTest {

    private fun row(id: Long, policy: NetworkPolicy = NetworkPolicy.ANY, status: DownloadStatus = DownloadStatus.QUEUED) =
        DownloadEntity(id = id, url = "https://x.org/$id", status = status, networkPolicy = policy, createdAt = id, updatedAt = id)

    private fun plan(
        dispatched: List<DownloadEntity>,
        waiting: List<DownloadEntity>,
        cfg: SchedulingConfig = SchedulingConfig(),
        unmetered: Boolean = true,
    ) = DispatchPlanner.plan(dispatched, waiting, cfg, unmetered)

    @Test fun `fills free slots in queue order up to the limit`() {
        val result = plan(dispatched = listOf(row(1)), waiting = (2L..10L).map { row(it) })
        assertEquals(listOf(2L, 3L), result.start.map { it.id })
        assertEquals(emptyList<Long>(), result.stop)
    }

    @Test fun `starts nothing when every slot is taken`() {
        val result = plan(dispatched = (1L..3L).map { row(it) }, waiting = listOf(row(4)))
        assertEquals(emptyList<DownloadEntity>(), result.start)
    }

    @Test fun `lowering the limit starts nothing new but stops nothing running`() {
        val result = plan(
            dispatched = (1L..3L).map { row(it, status = DownloadStatus.RUNNING) },
            waiting = listOf(row(4)),
            cfg = SchedulingConfig(maxConcurrent = 1),
        )
        assertEquals(emptyList<DownloadEntity>(), result.start)
        assertEquals(emptyList<Long>(), result.stop)
    }

    @Test fun `wifi-only rows wait on mobile data without blocking others`() {
        val result = plan(
            dispatched = emptyList(),
            waiting = listOf(row(1, NetworkPolicy.UNMETERED_ONLY), row(2), row(3, NetworkPolicy.UNMETERED_ONLY), row(4)),
            unmetered = false,
        )
        assertEquals(listOf(2L, 4L), result.start.map { it.id })
    }

    @Test fun `losing wifi stops wifi-only rows and hands their slots to the rest`() {
        val result = plan(
            dispatched = listOf(row(1, NetworkPolicy.UNMETERED_ONLY, DownloadStatus.RUNNING), row(2, status = DownloadStatus.RUNNING)),
            waiting = listOf(row(3), row(4)),
            unmetered = false,
        )
        assertEquals(listOf(1L), result.stop)
        assertEquals(listOf(3L, 4L), result.start.map { it.id })
    }

    @Test fun `the global wifi-only setting applies to every row`() {
        val cfg = SchedulingConfig(wifiOnly = true)
        val onMobile =
            plan(dispatched = listOf(row(1, status = DownloadStatus.RUNNING)), waiting = listOf(row(2)), cfg = cfg, unmetered = false)
        assertEquals(listOf(1L), onMobile.stop)
        assertEquals(emptyList<DownloadEntity>(), onMobile.start)

        val onWifi = plan(dispatched = emptyList(), waiting = listOf(row(2)), cfg = cfg, unmetered = true)
        assertEquals(listOf(2L), onWifi.start.map { it.id })
    }

    @Test fun `an out-of-range limit is clamped`() {
        val result = plan(dispatched = emptyList(), waiting = (1L..10L).map { row(it) }, cfg = SchedulingConfig(maxConcurrent = 99))
        assertEquals(SchedulingConfig.ALLOWED_MAX_CONCURRENT.last, result.start.size)
    }
}
