package com.downloader.core.download

import com.downloader.core.download.model.DownloadCategory

/**
 * MIME ↔ extension lookups and file categories. A plain table rather than android.webkit.MimeTypeMap
 * so the rules behave the same on every device and in JVM unit tests.
 */
internal object MimeTypes {

    private val extensionToMime = mapOf(
        // images
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "webp" to "image/webp", "heic" to "image/heic", "heif" to "image/heif", "bmp" to "image/bmp",
        "svg" to "image/svg+xml", "avif" to "image/avif",
        // video
        "mp4" to "video/mp4", "m4v" to "video/x-m4v", "mkv" to "video/x-matroska", "webm" to "video/webm",
        "mov" to "video/quicktime", "3gp" to "video/3gpp", "avi" to "video/x-msvideo",
        // audio
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "ogg" to "audio/ogg",
        "opus" to "audio/opus", "wav" to "audio/wav", "flac" to "audio/flac",
        // documents
        "pdf" to "application/pdf", "txt" to "text/plain", "csv" to "text/csv", "html" to "text/html",
        "htm" to "text/html", "json" to "application/json", "xml" to "application/xml",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odt" to "application/vnd.oasis.opendocument.text", "rtf" to "application/rtf",
        "epub" to "application/epub+zip", "sql" to "application/sql",
        // archives
        "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed",
        "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
        // apps
        "apk" to "application/vnd.android.package-archive",
    )

    /** Preferred extension per MIME type, for types that several extensions share. */
    private val mimeToExtension: Map<String, String> =
        extensionToMime.entries.groupBy({ it.value }, { it.key }).mapValues { (_, exts) -> exts.first() } +
            mapOf("image/jpg" to "jpg", "audio/mp3" to "mp3", "application/x-zip-compressed" to "zip")

    private val documentMimes = setOf(
        "application/pdf", "application/msword", "application/rtf", "application/json", "application/xml",
        "application/epub+zip", "application/sql", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
    )
    private val archiveMimes = setOf(
        "application/zip",
        "application/x-zip-compressed",
        "application/vnd.rar",
        "application/x-rar-compressed",
        "application/x-7z-compressed",
        "application/x-tar",
        "application/gzip",
        "application/x-gzip",
    )

    /** Strips parameters: "text/html; charset=utf-8" → "text/html". Returns null for blank input. */
    fun normalize(mimeType: String?): String? = mimeType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    fun extensionFor(mimeType: String?): String? = normalize(mimeType)?.let { mimeToExtension[it] }

    fun mimeForExtension(extension: String?): String? = extension?.lowercase()?.let { extensionToMime[it] }

    fun mimeForFileName(fileName: String): String? = fileName.substringAfterLast('.', missingDelimiterValue = "").takeIf { it.isNotEmpty() }
        ?.let(::mimeForExtension)

    /**
     * The best MIME type for a file: the server's, unless it is missing or the generic
     * "application/octet-stream", in which case the file name's extension decides.
     */
    fun resolve(serverMimeType: String?, fileName: String): String? {
        val server = normalize(serverMimeType)
        if (server != null && server != "application/octet-stream" && server != "binary/octet-stream") return server
        return mimeForFileName(fileName) ?: server
    }

    fun categoryFor(mimeType: String?): DownloadCategory {
        val mime = normalize(mimeType) ?: return DownloadCategory.OTHER
        return when {
            mime.startsWith("image/") -> DownloadCategory.IMAGE

            mime.startsWith("video/") -> DownloadCategory.VIDEO

            mime.startsWith("audio/") -> DownloadCategory.AUDIO

            mime == "application/vnd.android.package-archive" -> DownloadCategory.APK

            mime in archiveMimes -> DownloadCategory.ARCHIVE

            mime.startsWith("text/") || mime in documentMimes ||
                mime.startsWith("application/vnd.openxmlformats-officedocument.") ||
                mime.startsWith("application/vnd.oasis.opendocument.") -> DownloadCategory.DOCUMENT

            else -> DownloadCategory.OTHER
        }
    }
}
