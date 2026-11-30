package com.downloader.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One photo from https://picsum.photos/v2/list. */
@Serializable
data class PicsumPhoto(
    @SerialName("id") val id: String,
    @SerialName("author") val author: String = "",
    @SerialName("width") val width: Int = 0,
    @SerialName("height") val height: Int = 0,
    /** The photo's page on Unsplash. */
    @SerialName("url") val url: String = "",
    /** The full-size image; what Browse downloads. */
    @SerialName("download_url") val downloadUrl: String,
) {
    /** A small square version for the grid. */
    fun thumbnailUrl(sizePx: Int = 400) = "https://picsum.photos/id/$id/$sizePx/$sizePx"
}
