package com.downloader.core.download

import java.net.URLDecoder

/**
 * Picks a safe file name for a download, in this order:
 * the caller's name → Content-Disposition → last URL path segment → "download".
 * An extension is added from the MIME type when the name has none.
 */
object FileNameResolver {

    private const val FALLBACK = "download"
    private const val MAX_LENGTH = 120

    fun resolve(
        url: String,
        contentDisposition: String? = null,
        mimeType: String? = null,
        requestedName: String? = null,
    ): String {
        val raw = requestedName?.takeIf { it.isNotBlank() }
            ?: contentDisposition?.let(::fileNameFromContentDisposition)
            ?: fileNameFromUrl(url)
        var name = sanitize(raw ?: "")
        if (name.isEmpty()) name = FALLBACK

        if (!hasExtension(name)) {
            MimeTypes.extensionFor(mimeType)?.let { name = "$name.$it" }
        }
        return name
    }

    /** Handles both `filename*=UTF-8''na%C3%AFve.pdf` (RFC 6266/5987, preferred) and `filename="a.pdf"`. */
    fun fileNameFromContentDisposition(header: String): String? {
        val params = header.split(';').drop(1).map { it.trim() }
        params.firstOrNull { it.startsWith("filename*=", ignoreCase = true) }?.let { param ->
            val value = param.substringAfter('=').trim().trim('"')
            val encoded = value.substringAfter("''", missingDelimiterValue = value)
            val charset = value.substringBefore("''", missingDelimiterValue = "UTF-8").ifBlank { "UTF-8" }
            runCatching { URLDecoder.decode(encoded.replace("+", "%2B"), charset) }.getOrNull()
                ?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return params.firstOrNull { it.startsWith("filename=", ignoreCase = true) }
            ?.substringAfter('=')?.trim()?.trim('"')?.takeIf { it.isNotBlank() }
    }

    fun fileNameFromUrl(url: String): String? {
        val path = url.substringAfter("://", url).substringAfter('/', "")
            .substringBefore('?').substringBefore('#')
        val segment = path.trimEnd('/').substringAfterLast('/')
        if (segment.isEmpty()) return null
        return runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }.getOrDefault(segment)
    }

    /** Removes path separators, reserved and control characters, and leading dots; caps the length. */
    fun sanitize(name: String): String {
        val cleaned = name
            .substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\u0000-\\u001f\\u007f:*?\"<>|]"), "_")
            .trim()
            .trimStart('.')
            .trim()
        if (cleaned.length <= MAX_LENGTH) return cleaned
        val ext = cleaned.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 10 }
        return if (ext != null) cleaned.take(MAX_LENGTH - ext.length - 1) + "." + ext else cleaned.take(MAX_LENGTH)
    }

    private fun hasExtension(name: String): Boolean {
        val ext = name.substringAfterLast('.', "")
        return ext.isNotEmpty() && ext.length <= 10 && ext.all { it.isLetterOrDigit() }
    }
}
