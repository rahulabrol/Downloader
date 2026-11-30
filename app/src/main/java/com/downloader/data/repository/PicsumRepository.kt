package com.downloader.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.downloader.data.api.ApiService
import com.downloader.data.model.PicsumPhoto
import kotlinx.coroutines.flow.Flow
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** The picsum photo list for Browse, loaded a page at a time. */
@Singleton
class PicsumRepository @Inject constructor(private val api: ApiService) {

    fun photos(): Flow<PagingData<PicsumPhoto>> = Pager(
        config = PagingConfig(pageSize = PAGE_SIZE, initialLoadSize = PAGE_SIZE, enablePlaceholders = false),
        pagingSourceFactory = { PicsumPagingSource(api, PAGE_SIZE) },
    ).flow

    private companion object {
        const val PAGE_SIZE = 30
    }
}

class PicsumPagingSource(
    private val api: ApiService,
    private val pageSize: Int,
) : PagingSource<Int, PicsumPhoto>() {

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, PicsumPhoto> {
        val page = params.key ?: FIRST_PAGE
        return try {
            val photos = api.listPhotos(page, pageSize)
            LoadResult.Page(
                data = photos,
                prevKey = if (page == FIRST_PAGE) null else page - 1,
                nextKey = if (photos.isEmpty()) null else page + 1,
            )
        } catch (e: IOException) {
            LoadResult.Error(e)
        } catch (e: retrofit2.HttpException) {
            LoadResult.Error(e)
        }
    }

    override fun getRefreshKey(state: PagingState<Int, PicsumPhoto>): Int? =
        state.anchorPosition?.let { anchor ->
            state.closestPageToPosition(anchor)?.let { it.prevKey?.plus(1) ?: it.nextKey?.minus(1) }
        }

    private companion object {
        const val FIRST_PAGE = 1
    }
}
