package com.downloader.data.api

import com.downloader.data.model.PicsumPhoto
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Created by Rahul Abrol on 4/9/20.
 */
interface ApiService {
    /** [page] starts at 1. An empty list means there are no more pages. */
    @GET("v2/list")
    suspend fun listPhotos(@Query("page") page: Int, @Query("limit") limit: Int): List<PicsumPhoto>
}
