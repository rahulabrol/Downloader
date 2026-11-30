package com.downloader.core.download

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Finds http(s) links in free text: a pasted list, or whatever another app shared
 * ("Check this out: https://example.org/a.pdf!"). Keeps the order, drops duplicates.
 */
object LinkExtractor {

    private val candidate = Regex("""https?://[^\s<>"'`]+""", RegexOption.IGNORE_CASE)
    private const val TRAILING_PUNCTUATION = ".,;:!?'\""

    fun extract(text: String): List<String> =
        candidate.findAll(text)
            .map { trimTrailing(it.value) }
            .filter { it.toHttpUrlOrNull() != null }
            .distinct()
            .toList()

    /** Drops sentence punctuation after a link, and closing brackets that were not opened inside it. */
    private fun trimTrailing(link: String): String {
        var end = link.length
        while (end > 0) {
            val last = link[end - 1]
            val unbalanced = when (last) {
                ')' -> link.take(end).count { it == ')' } > link.take(end).count { it == '(' }
                ']' -> link.take(end).count { it == ']' } > link.take(end).count { it == '[' }
                '}' -> link.take(end).count { it == '}' } > link.take(end).count { it == '{' }
                else -> last in TRAILING_PUNCTUATION
            }
            if (!unbalanced) break
            end--
        }
        return link.take(end)
    }
}
