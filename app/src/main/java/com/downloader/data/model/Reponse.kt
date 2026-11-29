package com.downloader.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Created by Rahul Abrol on 4/9/20.
 */
@Serializable
data class Example(
    @SerialName("id")
    var id: String? = null,
    @SerialName("author")
    var author: String? = null,
    @SerialName("width")
    var width: Int? = null,
    @SerialName("height")
    var height: Int? = null,
    @SerialName("url")
    var url: String? = null,
    @SerialName("download_url")
    var downloadUrl: String? = null
) {
    @Transient
    var isDownloaded = false
}
