// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The parse layer of the phone's YouTube engine, checked with no network and no device.
//
// The engine is yt-dlp under Chaquopy, whose interpreter runs only on a device - so the offline seam a
// check can use is the parsing Kotlin does on the JSON `search` / `resolve` return: recorded answers in,
// [YouTubeHit]s and a [StreamInfo] out. The device side is proven by running the app; this file proves the
// Kotlin half of the pipeline is shaped right.
package mkd.ytmsd.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeSearchTest {

    @Test
    fun `the parse layer turns a search answer into rows the phone can show`() {
        val answer = """[
          {"id":"abc123","title":"First Result","channel":"Channel A","duration":201},
          {"id":"def456","title":"Second Result","channel":"Channel B","duration":605}
        ]"""
        val hits = parseHits(answer)
        assertEquals("the answer had two videos and the parse did not find two", 2, hits.size)
        assertEquals("the first row names the wrong video", "abc123", hits[0].id)
        assertEquals("the first row's title is wrong", "First Result", hits[0].title)
        assertEquals("the first row's channel is wrong", "Channel A", hits[0].channel)
        assertEquals("201 did not read as 201 seconds", 201, hits[0].durationSeconds)
        assertEquals("605 did not read as 605 seconds", 605, hits[1].durationSeconds)
        assertTrue("a row's label does not carry its title: " + hits[0].label(),
            hits[0].label().contains("First Result"))
        assertTrue("a row's label does not carry its length: " + hits[0].label(),
            hits[0].label().contains("3:21"))
    }

    @Test
    fun `a direct audio answer parses to a progressive stream with its header`() {
        val answer = """{"url":"https://example/stream-128","type":"progressive",
          "headers":{"User-Agent":"com.google.ios.youtube"}}"""
        val stream = parseStream(answer)
        assertTrue("the parse found no stream", stream != null)
        assertEquals("the parse took the wrong audio", "https://example/stream-128", stream!!.url)
        assertEquals("a direct audio url must play as progressive, not dash", "progressive", stream.type)
        assertTrue("the stream carries no User-Agent to send with it: " + stream.headers,
            stream.headers.containsKey("User-Agent"))
    }

    @Test
    fun `a manifest-only answer parses to a dash stream`() {
        val answer = """{"url":"https://manifest.googlevideo.com/api/manifest/dash/nid/x",
          "type":"dash","headers":{"User-Agent":"Mozilla/5.0"}}"""
        val stream = parseStream(answer)
        assertTrue("the manifest-only answer parsed to nothing", stream != null)
        assertEquals("a manifest stream must play as dash", "dash", stream!!.type)
        assertEquals("the manifest stream url is wrong",
            "https://manifest.googlevideo.com/api/manifest/dash/nid/x", stream.url)
    }

    @Test
    fun `an empty answer parses to no stream, and a headerless one keeps the url`() {
        assertTrue("an empty answer parsed to a stream", parseStream("{}") == null)
        assertTrue("a blank answer parsed to a stream", parseStream("") == null)
        val headerless = parseStream("""{"url":"https://example/a","type":"progressive"}""")
        assertTrue("the parse dropped a url with no headers", headerless != null)
        assertTrue("the parse invented headers it was not given: " + headerless!!.headers,
            headerless.headers.isEmpty())
        assertTrue("an empty search answer parsed to rows", parseHits("[]").isEmpty())
    }
}