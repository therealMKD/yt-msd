// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The phone's YouTube search, checked with no network: the real `assets/extractor.js` run by QuickJS against
// a bridge that names a recorded YouTube answer. This is the same seam every other check in this app uses -
// a check names a scripted host and a fixed clock; a search check names a bridge and a canned answer. The
// whole search-and-resolve pipeline, the script and the parsing included, runs offline and deterministically.
package dev.ytmsd.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The bridge a check names: it answers from recorded bytes and reaches nothing. */
private class CannedBridge(
    private val searchAnswer: String,
    private val playerAnswer: String,
) : HttpBridge {
    var lastSearchBody: String = ""
    override fun post(url: String, method: String, headersJson: String, body: String): String =
        when {
            url.contains("/search") -> { lastSearchBody = body; searchAnswer }
            url.contains("/player") -> playerAnswer
            else -> throw java.io.IOException("The bridge was asked for " + url)
        }
}

class YouTubeSearchTest {

    private fun extractor(bridge: HttpBridge): YouTubeExtractor =
        quickJsExtractor(File(readExtractorPath()).readText(), bridge)

    private fun readExtractorPath(): String {
        val candidates = listOf(
            "src/main/assets/extractor.js",
            "../app/src/main/assets/extractor.js",
            "app/src/main/assets/extractor.js",
        )
        return candidates.firstOrNull { File(it).isFile }
            ?: error("The check cannot find assets/extractor.js from " + File(".").absolutePath)
    }

    private val searchAnswer =
        """{"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
          {"itemSectionRenderer":{"contents":[
            {"videoRenderer":{"videoId":"abc123","title":{"runs":[{"text":"First Result"}]},
             "ownerText":{"runs":[{"text":"Channel A"}]},"lengthText":{"simpleText":"3:21"}}},
            {"videoRenderer":{"videoId":"def456","title":{"runs":[{"text":"Second Result"}]},
             "ownerText":{"runs":[{"text":"Channel B"}]},"lengthText":{"simpleText":"10:05"}}}
          ]}}]}}}}}"""

    @Test
    fun `the extractor turns a search answer into rows the phone can show`() {
        val hits = extractor(CannedBridge(searchAnswer, "{}")).search("anything")
        assertEquals("the answer had two videos and the search did not find two", 2, hits.size)
        assertEquals("the first row names the wrong video", "abc123", hits[0].id)
        assertEquals("the first row's title is wrong", "First Result", hits[0].title)
        assertEquals("the first row's channel is wrong", "Channel A", hits[0].channel)
        assertEquals("3:21 did not read as 201 seconds", 201, hits[0].durationSeconds)
        assertEquals("10:05 did not read as 605 seconds", 605, hits[1].durationSeconds)
        assertTrue("a row's label does not carry its title: " + hits[0].label(),
            hits[0].label().contains("First Result"))
        assertTrue("a row's label does not carry its length: " + hits[0].label(),
            hits[0].label().contains("3:21"))
    }

    @Test
    fun `the extractor sends the query and the Android client it is told to send`() {
        val bridge = CannedBridge(searchAnswer, "{}")
        extractor(bridge).search("neon light")
        assertTrue("the search body did not carry the query: " + bridge.lastSearchBody,
            bridge.lastSearchBody.contains("neon light"))
        assertTrue("the search body did not name the Android client: " + bridge.lastSearchBody,
            bridge.lastSearchBody.contains("ANDROID"))
    }

    @Test
    fun `the extractor picks the richest audio out of a player answer, with its header`() {
        val player =
            """{"streamingData":{"adaptiveFormats":[
              {"url":"https://example/stream-96","mimeType":"audio/mp4","bitrate":96000},
              {"url":"https://example/stream-128","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":128000},
              {"url":"https://example/video","mimeType":"video/mp4","bitrate":4000000}
            ]}}"""
        val stream = extractor(CannedBridge("[]", player)).resolve("abc123")
        assertTrue("the resolve found no stream", stream != null)
        assertEquals("the resolve took the wrong audio", "https://example/stream-128", stream!!.url)
        assertTrue("the stream carries no User-Agent to send with it: " + stream.headers,
            stream.headers.containsKey("User-Agent"))
    }

    @Test
    fun `an empty query searches nothing, and a player with no audio resolves nothing`() {
        assertTrue("an empty query asked YouTube",
            extractor(CannedBridge(searchAnswer, "{}")).search("   ").isEmpty())
        assertTrue("a player with no audio resolved a stream",
            extractor(CannedBridge("[]", """{"streamingData":{}}""")).resolve("abc123") == null)
    }
}