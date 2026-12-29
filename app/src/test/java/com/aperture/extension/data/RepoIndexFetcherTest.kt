package com.aperture.extension.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepoIndexFetcherTest {

    @Test
    fun `parses apk extension index and resolves relative apk and icon urls`() {
        val raw = """
            [
              {
                "name": "Tachiyomi: Sample Manga",
                "pkg": "eu.example.extension.en.sample",
                "apk": "sample-v1.2.apk",
                "lang": "en",
                "version": "1.2.0",
                "nsfw": 0,
                "sources": [
                  { "name": "Sample", "lang": "en", "baseUrl": "https://manga.example.org" },
                  { "name": "Sample ES", "lang": "es", "baseUrl": "https://es.example.org" }
                ]
              }
            ]
        """.trimIndent()

        val entries = RepoIndexFetcher.parseRepoIndex(
            rawJson = raw,
            sourceUrl = "https://cdn.example.com/repo/index.min.json",
        ).getOrThrow()

        assertEquals(1, entries.size)
        val e = entries.single()
        assertEquals("Sample Manga", e.name)
        assertEquals("manga", e.type)
        assertEquals("apk", e.format)
        assertFalse(e.nsfw)
        assertEquals(listOf("en", "es"), e.languages)
        assertEquals("https://cdn.example.com/repo/apk/sample-v1.2.apk", e.downloadUrl)
        assertEquals("https://cdn.example.com/repo/icon/eu.example.extension.en.sample.png", e.iconUrl)
    }

    @Test
    fun `parses js extension index entries cleanly`() {
        val raw = """
            [
              {
                "name": "Example JS Manga",
                "id": 123456,
                "baseUrl": "https://reader.example.com",
                "lang": "en",
                "isNsfw": false,
                "sourceCodeUrl": "https://raw.example.com/repo/src/en/example.js",
                "version": "1.0.5",
                "itemType": 0,
                "sourceCodeLanguage": 1
              },
              {
                "name": "Example JS Novel",
                "id": 999,
                "baseUrl": "https://novel.example.com",
                "lang": "en",
                "isNsfw": true,
                "sourceCodeUrl": "https://raw.example.com/repo/src/en/novel.js",
                "version": "2.0.0",
                "itemType": 2,
                "sourceCodeLanguage": 1
              }
            ]
        """.trimIndent()

        val entries = RepoIndexFetcher.parseRepoIndex(
            rawJson = raw,
            sourceUrl = "https://raw.example.com/repo/index.json",
        ).getOrThrow()

        assertEquals(2, entries.size)
        assertEquals("manga", entries[0].type)
        assertEquals("js", entries[0].format)
        assertFalse(entries[0].nsfw)
        assertEquals("novel", entries[1].type)
        assertTrue(entries[1].nsfw)
    }

    @Test
    fun `rejects invalid json or non-http urls`() {
        assertTrue(RepoIndexFetcher.parseRepoIndex("not-json", "https://example.com/index.json").isFailure)
        assertEquals(null, RepoIndexFetcher.validateHttpUrl("javascript:alert(1)"))
        assertEquals(null, RepoIndexFetcher.validateHttpUrl("file:///etc/passwd"))
        assertTrue(RepoIndexFetcher.validateHttpUrl("https://example.com/index.min.json") != null)
    }
}
