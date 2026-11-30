package com.downloader.data

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.testing.TestPager
import com.downloader.data.api.ApiService
import com.downloader.data.model.PicsumPhoto
import com.downloader.data.repository.PicsumPagingSource
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicsumPagingSourceTest {

    /** Three pages of two photos, then an empty page. */
    private class FakeApi(var failWith: IOException? = null) : ApiService {
        val requested = mutableListOf<Int>()
        override suspend fun listPhotos(page: Int, limit: Int): List<PicsumPhoto> {
            requested += page
            failWith?.let { throw it }
            if (page > 3) return emptyList()
            return (1..limit).map { i ->
                val id = "${(page - 1) * limit + i}"
                PicsumPhoto(id = id, downloadUrl = "https://p/$id")
            }
        }
    }

    private val config = PagingConfig(pageSize = 2, enablePlaceholders = false)

    @Test fun `loads pages in order starting at 1`() = runTest {
        val api = FakeApi()
        val pager = TestPager(config, PicsumPagingSource(api, pageSize = 2))

        val first = pager.refresh() as PagingSource.LoadResult.Page
        assertEquals(listOf("1", "2"), first.data.map { it.id })
        assertNull(first.prevKey)
        assertEquals(2, first.nextKey)

        val second = pager.append() as PagingSource.LoadResult.Page
        assertEquals(listOf("3", "4"), second.data.map { it.id })
        assertEquals(listOf(1, 2), api.requested)
    }

    @Test fun `an empty page ends the list`() = runTest {
        val pager = TestPager(config, PicsumPagingSource(FakeApi(), pageSize = 2))
        pager.refresh()
        pager.append()
        pager.append()
        val end = pager.append() as PagingSource.LoadResult.Page
        assertTrue(end.data.isEmpty())
        assertNull(end.nextKey)
    }

    @Test fun `network errors become a retryable error`() = runTest {
        val pager = TestPager(config, PicsumPagingSource(FakeApi(failWith = IOException("offline")), pageSize = 2))
        val result = pager.refresh()
        assertTrue(result is PagingSource.LoadResult.Error)
    }
}
