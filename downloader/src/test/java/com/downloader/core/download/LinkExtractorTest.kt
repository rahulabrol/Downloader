package com.downloader.core.download

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkExtractorTest {

    @Test fun `finds links in a sentence and drops trailing punctuation`() {
        assertEquals(
            listOf("https://example.org/a.pdf", "http://cdn.example.org/b.zip"),
            LinkExtractor.extract("Grab https://example.org/a.pdf, and http://cdn.example.org/b.zip!"),
        )
    }

    @Test fun `one per line, duplicates removed, order kept`() {
        val text = "https://x.org/1\nhttps://x.org/2\n\nhttps://x.org/1\n"
        assertEquals(listOf("https://x.org/1", "https://x.org/2"), LinkExtractor.extract(text))
    }

    @Test fun `keeps balanced parentheses but drops a closing one around the link`() {
        assertEquals(
            listOf("https://en.wikipedia.org/wiki/Java_(programming_language)"),
            LinkExtractor.extract("(see https://en.wikipedia.org/wiki/Java_(programming_language))"),
        )
    }

    @Test fun `keeps query strings and fragments`() {
        assertEquals(
            listOf("https://x.org/dl?id=7&token=a%20b#part"),
            LinkExtractor.extract("link: https://x.org/dl?id=7&token=a%20b#part."),
        )
    }

    @Test fun `ignores things that are not http links`() {
        assertEquals(emptyList<String>(), LinkExtractor.extract("ftp://x.org/a mailto:me@x.org https:// nothing"))
    }
}
