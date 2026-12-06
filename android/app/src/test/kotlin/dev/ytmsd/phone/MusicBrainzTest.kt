// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (dev.ytmsd.phone).
//
// The web behind a cover, standing in for by a table of addresses.
//
// A cover is four asks: the recording searched for by the two names, the releases that recording is on, the
// Cover Art Archive's front picture of a release, and the 250 px picture of it. Every one of them is the
// public web, and the answers the app has to survive are not the ones the web gives when it is feeling
// well: the Archive answers its front address with a redirect from https to an http address at archive.org,
// which a Java connection will not cross by itself; MusicBrainz answers 429 and 503 to an app that has
// asked too much; a release has no pictures on it; a search has no recordings in it; and a phone is out of
// range of the radio. Every one of those is what the bar draws its placeholder for, and only one of them -
// the service at its limit - means the phone has to stop asking.
//
// [MusicBrainzCoverSource] takes the asking itself as a parameter, so these checks stand a web behind the
// source out of a table, count the addresses it was asked, and read the outcome the source is left with.
// No check here touches the public web.
//
//   M1   the search, the release, and the archive's front picture
//   M2   the archive's redirect from https to http is walked
//   M3   a bare Location is read against the address that answered it
//   M4   a release whose front endpoint has nothing is read out of the archive's listing
//   M5   the front picture of a listing is the one the archive marks front
//   M6   a listing written in the old names still has the same picture
//   M7   a listing with no front marking is answered with its first picture
//   M8   the recordings a search ranked are tried in the order it ranked them
//   M9   a release with no pictures on it is a cover not there
//   M10  a release lookup with no releases in it is a cover not there
//   M11  a service at its limit is asked once and then left alone
//   M12  the asking stops the moment the service says it is at its limit
//   M13  a recording named by no title is not asked at all
//   M14  a phone out of range of the radio is a cover not there
//   M15  a redirect that keeps pointing is not walked around
//   M16  the search names the recording by both names, quoted
//   M17  the archive's addresses are the 250 px front and the listing
//   M18  an answer with no bytes is not a cover
//   M19  the line and the tag this phone writes about a cover
//   M20  a lookup's releases are read in both shapes MusicBrainz answers
//   M21  an answer that is not json is an answer with nothing in it
//   M22  the user agent names this app, its build, and a place to reach them
//   M23  the asks of one cover are spaced by the limit the service states
//   M24  the first ask of a cover waits for nothing
//   M25  a walked redirect is asked on the same spacing as the address that pointed at it
//   M26  the spacing is a check's own when a check says there is none
//   M27  a recording named by no artist is asked by its title alone
//   M28  the search leaves the artist clause out when the file carries no artist
package dev.ytmsd.phone

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicBrainzTest {

    private val picture = byteArrayOf(7, 7, 7)
    private val query = CoverQuery("A2O Lite", "Yesterday")

    /** The web a cover check stands behind: answers out of a table, and every address it was asked. */
    private class FakeWeb {
        val answers = mutableMapOf<String, CoverAnswer?>()
        val asked = mutableListOf<String>()

        fun open(url: String, userAgent: String): CoverAnswer? {
            asked.add(url)
            return answers[url]
        }

        /** The source, asked to make no connections of its own. */
        fun source(): MusicBrainzCoverSource =
            MusicBrainzCoverSource(userAgent = MusicBrainz.userAgentFor("3.5"), open = ::open)

        /**
         * The source with the pacing the constructor carries by default - the phone's own - and a [gaps] list
         * the check reads the waits out of. No pacing number is passed here on purpose: this is the source a
         * phone builds when it asks for a cover, and the pacing it keeps is the pacing being checked.
         */
        fun defaultPacedSource(gaps: MutableList<Long>): MusicBrainzCoverSource =
            MusicBrainzCoverSource(
                userAgent = MusicBrainz.userAgentFor("3.5"),
                open = ::open,
                pause = { millis -> gaps.add(millis) },
            )
    }

    /** An address answered with a body. */
    private fun served(words: String): CoverAnswer = CoverAnswer(200, words.toByteArray(Charsets.UTF_8), null)

    /** The web that answers a search for [query] with one recording, which is on one release. */
    private fun webOf(release: String = "rel-1", front: CoverAnswer? = null): FakeWeb {
        val web = FakeWeb()
        web.answers[MusicBrainz.searchUrlFor(query)] = served("""{"recordings":[{"id":"rec-1"}]}""")
        web.answers[MusicBrainz.recordingLookupUrlFor("rec-1")] = served("""{"releases":[{"id":"$release"}]}""")
        if (front != null) web.answers[CoverArt.frontUrlFor(release)] = front
        return web
    }

    @Test
    fun `the search, the release, and the archive's front picture`() {
        val web = webOf(front = CoverAnswer(200, picture, null))
        val source = web.source()
        assertArrayEquals(picture, source.coverFor(query))
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
        // Four asks, in the order the chain asks them, and not one more.
        assertEquals(
            listOf(
                MusicBrainz.searchUrlFor(query),
                MusicBrainz.recordingLookupUrlFor("rec-1"),
                CoverArt.frontUrlFor("rel-1"),
            ),
            web.asked,
        )
    }

    @Test
    fun `the archive's redirect from https to http is walked`() {
        val web = webOf(
            front = CoverAnswer(307, null, "http://archive.org/covers/rel-1-250.jpg"),
        )
        web.answers["http://archive.org/covers/rel-1-250.jpg"] = CoverAnswer(200, picture, null)
        val source = web.source()
        assertArrayEquals(picture, source.coverFor(query))
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
        // The scheme change is crossed by hand: a Java connection will not take it, and an app that will not
        // take it has no album covers.
        assertTrue(web.asked.contains("http://archive.org/covers/rel-1-250.jpg"))
    }

    @Test
    fun `a bare Location is read against the address that answered it`() {
        val web = webOf(front = CoverAnswer(302, null, "/covers/rel-1-250.jpg"))
        web.answers["${CoverArt.HOST}/covers/rel-1-250.jpg"] = CoverAnswer(200, picture, null)
        assertArrayEquals(picture, web.source().coverFor(query))
        assertTrue(web.asked.contains("${CoverArt.HOST}/covers/rel-1-250.jpg"))
    }

    @Test
    fun `a release whose front endpoint has nothing is read out of the archive's listing`() {
        val web = webOf(front = CoverAnswer(404, null, null))
        web.answers[CoverArt.listingUrlFor("rel-1")] =
            served("""{"images":[{"thumbnails":{"250":"https://archive.org/rel-1-250.jpg"}}]}""")
        web.answers["https://archive.org/rel-1-250.jpg"] = CoverAnswer(200, picture, null)
        val source = web.source()
        assertArrayEquals(picture, source.coverFor(query))
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
        assertTrue(web.asked.contains(CoverArt.listingUrlFor("rel-1")))
    }

    @Test
    fun `the front picture of a listing is the one the archive marks front`() {
        val web = webOf(front = CoverAnswer(404, null, null))
        web.answers[CoverArt.listingUrlFor("rel-1")] = served(
            """{"images":[""" +
                """{"front":false,"thumbnails":{"250":"https://archive.org/back.jpg"}},""" +
                """{"front":true,"thumbnails":{"250":"https://archive.org/front.jpg"}}]}""",
        )
        web.answers["https://archive.org/front.jpg"] = CoverAnswer(200, picture, null)
        assertArrayEquals(picture, web.source().coverFor(query))
        assertFalse(web.asked.contains("https://archive.org/back.jpg"))
    }

    @Test
    fun `a listing written in the old names still has the same picture`() {
        val web = webOf(front = CoverAnswer(404, null, null))
        // `small` is the Archive's deprecated name for the same 250 px picture.
        web.answers[CoverArt.listingUrlFor("rel-1")] =
            served("""{"images":[{"types":["Front"],"thumbnails":{"small":"https://archive.org/small.jpg"}}]}""")
        web.answers["https://archive.org/small.jpg"] = CoverAnswer(200, picture, null)
        // The outcome is the answer of the lookup that fetched the picture, so the check reads it off that
        // same lookup: a new lookup has fetched nothing and has no outcome to name.
        val source = web.source()
        assertArrayEquals(picture, source.coverFor(query))
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
    }

    @Test
    fun `a listing with no front marking is answered with its first picture`() {
        val web = webOf(front = CoverAnswer(404, null, null))
        web.answers[CoverArt.listingUrlFor("rel-1")] = served(
            """{"images":[{"image":"https://archive.org/only.jpg"},{"image":"https://archive.org/next.jpg"}]}""",
        )
        web.answers["https://archive.org/only.jpg"] = CoverAnswer(200, picture, null)
        assertArrayEquals(picture, web.source().coverFor(query))
        assertFalse(web.asked.contains("https://archive.org/next.jpg"))
    }

    @Test
    fun `the recordings a search ranked are tried in the order it ranked them`() {
        val web = FakeWeb()
        web.answers[MusicBrainz.searchUrlFor(query)] = served(
            """{"recordings":[{"id":"rec-1"},{"id":"rec-2"},{"id":"rec-3"},{"id":"rec-4"}]}""",
        )
        // The first recording has no releases, the second has a release with no pictures, and the third has
        // the cover - the way a person's recording is the third answer the search gave.
        web.answers[MusicBrainz.recordingLookupUrlFor("rec-1")] = served("""{"releases":[]}""")
        web.answers[MusicBrainz.recordingLookupUrlFor("rec-2")] = served("""{"releases":{"release":[{"id":"rel-2"}]}}""")
        web.answers[CoverArt.frontUrlFor("rel-2")] = CoverAnswer(404, null, null)
        web.answers[CoverArt.listingUrlFor("rel-2")] = served("""{"images":[]}""")
        web.answers[MusicBrainz.recordingLookupUrlFor("rec-3")] = served("""{"releases":[{"id":"rel-3"}]}""")
        web.answers[CoverArt.frontUrlFor("rel-3")] = CoverAnswer(200, picture, null)
        val source = web.source()
        assertArrayEquals(picture, source.coverFor(query))
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
        // The fourth recording the search ranked is not asked about: the app asks for the number of tries it
        // is allowed and no more.
        assertFalse(web.asked.contains(MusicBrainz.recordingLookupUrlFor("rec-4")))
    }

    @Test
    fun `a release with no pictures on it is a cover not there`() {
        val web = webOf(front = CoverAnswer(404, null, null))
        web.answers[CoverArt.listingUrlFor("rel-1")] = served("""{"images":[]}""")
        val source = web.source()
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.NONE, source.outcomeForChecks)
    }

    @Test
    fun `a release lookup with no releases in it is a cover not there`() {
        val web = FakeWeb()
        web.answers[MusicBrainz.searchUrlFor(query)] = served("""{"recordings":[{"id":"rec-1"}]}""")
        web.answers[MusicBrainz.recordingLookupUrlFor("rec-1")] = served("""{"releases":[]}""")
        val source = web.source()
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.NONE, source.outcomeForChecks)
        // The Archive is not asked about a release the lookup did not name.
        assertEquals(listOf(MusicBrainz.searchUrlFor(query), MusicBrainz.recordingLookupUrlFor("rec-1")), web.asked)
    }

    @Test
    fun `a service at its limit is asked once and then left alone`() {
        val web = FakeWeb()
        web.answers[MusicBrainz.searchUrlFor(query)] = CoverAnswer(MusicBrainz.RATE_LIMITED, null, null)
        // The next track's search is answered the same way: a server at its limit says it to the next ask
        // too, and this check is about what the app does with that answer, not about a server that answers
        // one address and goes quiet on the rest.
        web.answers[MusicBrainz.searchUrlFor(CoverQuery("A2O Lite", "Today"))] =
            CoverAnswer(MusicBrainz.RATE_LIMITED, null, null)
        val source = web.source()
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.RATE_LIMITED, source.outcomeForChecks)
        assertEquals(1, web.asked.size)
        // The next track asks once, and stops. An app that keeps calling a server that has told it to come
        // back later is what makes the server say it to everyone.
        assertNull(source.coverFor(CoverQuery("A2O Lite", "Today")))
        assertEquals(2, web.asked.size)
        assertEquals(CoverOutcome.RATE_LIMITED, source.outcomeForChecks)
    }

    @Test
    fun `the asking stops the moment the service says it is at its limit`() {
        val web = FakeWeb()
        web.answers[MusicBrainz.searchUrlFor(query)] = served("""{"recordings":[{"id":"rec-1"}]}""")
        web.answers[MusicBrainz.recordingLookupUrlFor("rec-1")] =
            served("""{"releases":[{"id":"rel-1"},{"id":"rel-2"}]}""")
        web.answers[CoverArt.frontUrlFor("rel-1")] = CoverAnswer(MusicBrainz.SERVICE_UNAVAILABLE, null, null)
        val source = web.source()
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.RATE_LIMITED, source.outcomeForChecks)
        // The second release's front address is not asked about: a phone that has been told to come back
        // later does not keep asking.
        assertFalse(web.asked.contains(CoverArt.frontUrlFor("rel-2")))
    }


    @Test
    fun `a recording named by no title is not asked at all`() {
        val web = FakeWeb()
        web.answers[MusicBrainz.searchUrlFor(query)] = served("""{"recordings":[{"id":"rec-1"}]}""")
        val source = web.source()
        assertNull(source.coverFor(CoverQuery("A2O Lite", "")))
        assertEquals(CoverOutcome.NOT_ASKABLE, source.outcomeForChecks)
        assertNull(source.coverFor(CoverQuery("A2O Lite", "   ")))
        assertEquals(CoverOutcome.NOT_ASKABLE, source.outcomeForChecks)
        assertNull(source.coverFor(CoverQuery("", "")))
        assertEquals(CoverOutcome.NOT_ASKABLE, source.outcomeForChecks)
        // Not one address asked: a search with nothing in it is a search that asks about everything.
        assertTrue(web.asked.isEmpty())
    }

    @Test
    fun `a recording named by no artist is asked by its title alone`() {
        // A good many of the files this phone plays carry a title and no artist, and a phone that would not
        // ask about them found no cover for a recording it has the words for. The title is the ask.
        val titleOnly = CoverQuery("", "Yesterday")
        val web = FakeWeb()
        web.answers[MusicBrainz.searchUrlFor(titleOnly)] = served("""{"recordings":[{"id":"rec-1"}]}""")
        web.answers[MusicBrainz.recordingLookupUrlFor("rec-1")] = served("""{"releases":[{"id":"rel-1"}]}""")
        web.answers[CoverArt.frontUrlFor("rel-1")] = CoverAnswer(200, picture, null)
        val source = web.source()
        assertArrayEquals(picture, source.coverFor(titleOnly))
        assertEquals(CoverOutcome.FOUND, source.outcomeForChecks)
        // The whole chain is asked for a file with one name on it, as it is for a file with two.
        assertEquals(
            listOf(
                MusicBrainz.searchUrlFor(titleOnly),
                MusicBrainz.recordingLookupUrlFor("rec-1"),
                CoverArt.frontUrlFor("rel-1"),
            ),
            web.asked,
        )
    }

    @Test
    fun `the search leaves the artist clause out when the file carries no artist`() {
        // `artist:""` is a clause that matches nothing. A search that carries it answers with nothing, which
        // is a bar with no picture on a phone that has the title and a signal.
        assertEquals("""recording:"Yesterday"""", MusicBrainz.queryFor(CoverQuery("", "Yesterday")))
        assertEquals("""recording:"Yesterday"""", MusicBrainz.queryFor(CoverQuery("   ", "Yesterday")))
        val url = MusicBrainz.searchUrlFor(CoverQuery("", "Yesterday"))
        assertFalse(url.contains("artist"))
        assertTrue(url.contains("%22Yesterday%22"))
    }

    @Test
    fun `a phone out of range of the radio is a cover not there`() {
        val web = FakeWeb()
        val source = web.source()
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.NONE, source.outcomeForChecks)
        // The bar draws its placeholder for this exactly as it draws it for a recording with no cover, and
        // the app says nothing to the person who is listening.
        assertEquals(1, web.asked.size)
    }

    @Test
    fun `an answer with nothing in it is a cover not there`() {
        val web = webOf(front = CoverAnswer(200, ByteArray(0), null))
        web.answers[CoverArt.listingUrlFor("rel-1")] = CoverAnswer(404, null, null)
        val source = web.source()
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.NONE, source.outcomeForChecks)
    }

    @Test
    fun `a redirect that keeps pointing is not walked around`() {
        val front = CoverArt.frontUrlFor("rel-1")
        val web = webOf(front = CoverAnswer(307, null, front))
        val source = web.source()
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.NONE, source.outcomeForChecks)
        // A phone's radio is not a maze to be walked around: the walking stops at the app's own number of
        // hops, and does not go on to the hop after it. The two lookups and the release's listing are asked
        // once each on the way; the address that keeps pointing is the one asked to the limit.
        assertEquals(MusicBrainzCoverSource.MAX_HOPS + 1, web.asked.count { it == front })
    }

    @Test
    fun `the search names the recording by both names, quoted`() {
        assertEquals("""artist:"A2O Lite" recording:"Yesterday"""", MusicBrainz.queryFor(query))
        val url = MusicBrainz.searchUrlFor(query)
        assertTrue(url.startsWith("${MusicBrainz.SEARCH_HOST}/recording/?fmt=json&limit=${MusicBrainz.RECORDING_TRIES}&query="))
        // The retired v1 search service answers 410 Gone - not a redirect, not a picture, not "ask again
        // later", and therefore an answer the cover chain has nothing to do with. An app that asked it found no
        // cover for any track, on every track, forever, and said nothing. The search is pinned to the v2 web
        // service so that answer cannot come back in through a host typed by hand.
        assertEquals("https://musicbrainz.org/ws/2", MusicBrainz.SEARCH_HOST)
        assertFalse("the retired v1 search service is still being asked", url.contains("/ws/1/"))
        assertTrue(url.contains("artist%3A"))
        assertTrue(url.contains("%22Yesterday%22"))
        assertEquals(
            "${MusicBrainz.LOOKUP_HOST}/recording/rec-1?fmt=json&inc=releases",
            MusicBrainz.recordingLookupUrlFor("rec-1"),
        )
    }

    @Test
    fun `the archive's addresses are the 250 px front and the listing`() {
        assertEquals(250, CoverArt.SIZE)
        assertEquals("${CoverArt.HOST}/release/rel-1/front-250", CoverArt.frontUrlFor("rel-1"))
        assertEquals("${CoverArt.HOST}/release/rel-1", CoverArt.listingUrlFor("rel-1"))
    }

    @Test
    fun `an answer with no bytes is not a cover`() {
        assertNull(MusicBrainz.bytesOf(query, ByteArray(0)))
        assertNull(MusicBrainz.bytesOf(query, null))
        assertNull(MusicBrainz.bytesOf(CoverQuery("A2O Lite", "  "), picture))
        assertArrayEquals(picture, MusicBrainz.bytesOf(query, picture))
    }

    @Test
    fun `the line and the tag this phone writes about a cover`() {
        assertEquals("yt-msd-cover: A2O Lite - Yesterday: cover", MusicBrainz.logLine(query, true))
        assertEquals(
            "yt-msd-cover: A2O Lite - Yesterday: no cover",
            MusicBrainz.logLine(" A2O Lite ", " Yesterday ", false),
        )
        assertEquals("#cover: A2O Lite - Yesterday", MusicBrainz.tagWords(query, true))
        assertEquals("#no-cover: A2O Lite - Yesterday", MusicBrainz.tagWords(query, false))
    }

    @Test
    fun `a lookup's releases are read in both shapes MusicBrainz answers`() {
        // A lookup answers `releases` as an object carrying a `release` array; a search answers it as the
        // array itself. Both are answers this code asks for, so both are read.
        assertEquals(listOf("rel-1"), releaseIdsOf("""{"releases":{"release":[{"id":"rel-1"}]}}"""))
        assertEquals(listOf("rel-1"), releaseIdsOf("""{"releases":[{"id":"rel-1"}]}"""))
        assertEquals(listOf("rel-1", "rel-2"), releaseIdsOf("""{"releases":[{"id":"rel-1"},{"id":"rel-2"}]}"""))
        assertTrue(releaseIdsOf("""{"releases":[]}""").isEmpty())
        assertTrue(releaseIdsOf("{}").isEmpty())
    }

    @Test
    fun `an answer that is not json is an answer with nothing in it`() {
        assertTrue(recordingsOf("not json at all").isEmpty())
        assertTrue(releaseIdsOf("not json at all").isEmpty())
        assertNull(frontThumbOf("not json at all"))
        // A recording with no id in it is not a recording the app can look up.
        assertTrue(recordingsOf("""{"recordings":[{"id":""},{"title":"Yesterday"}]}""").isEmpty())
        // A listing whose front picture has no 250 px picture and no image of its own has nothing to fetch.
        assertNull(frontThumbOf("""{"images":[{"thumbnails":{}}]}"""))
    }

    @Test
    fun `the asks of one cover are spaced by the limit the service states`() {
        // MusicBrainz asks a caller for no more than one request a second and answers a caller over that
        // limit with 503. A cover is a chain of asks, and a chain asked as fast as a thread can ask it is a
        // chain that spends its first second well and its second in answers that say come back later - a bar
        // with no picture on a phone with a signal and a full database of covers behind the answer.
        val web = webOf(front = CoverAnswer(200, picture, null))
        val gaps = mutableListOf<Long>()
        val source = web.defaultPacedSource(gaps)
        assertArrayEquals(picture, source.coverFor(query))
        assertEquals(3, web.asked.size)
        assertEquals(listOf(MusicBrainz.PACING_MS.toLong(), MusicBrainz.PACING_MS.toLong()), gaps)
    }

    @Test
    fun `the first ask of a cover waits for nothing`() {
        // The spacing is between asks. A phone that paused before the first one of them would be a phone
        // that made a person wait a second for a picture it was not yet asking about.
        val web = webOf(front = CoverAnswer(200, picture, null))
        val gaps = mutableListOf<Long>()
        web.defaultPacedSource(gaps).coverFor(query)
        assertEquals("one gap fewer than asks", web.asked.size - 1, gaps.size)
    }

    @Test
    fun `a walked redirect is asked on the same spacing as the address that pointed at it`() {
        // A hop is an ask of the web. A chain that walked five hops in five milliseconds was five asks to a
        // server that counts every one of them.
        val web = webOf(front = CoverAnswer(307, null, "http://archive.org/covers/rel-1-250.jpg"))
        web.answers["http://archive.org/covers/rel-1-250.jpg"] = CoverAnswer(200, picture, null)
        val gaps = mutableListOf<Long>()
        assertArrayEquals(picture, web.defaultPacedSource(gaps).coverFor(query))
        assertEquals(4, web.asked.size)
        assertEquals(3, gaps.size)
        assertTrue("every gap is at least the published second", gaps.all { it >= 1_000L })
    }

    @Test
    fun `a cover asked of a service at its limit spends its asks on the pacing and not on the service`() {
        // The asking stops the moment the service says it is at its limit, so the phone cannot be the thing
        // that keeps a loaded server down. The asks it did make were spaced.
        val web = webOf(front = CoverAnswer(MusicBrainz.SERVICE_UNAVAILABLE, null, null))
        val gaps = mutableListOf<Long>()
        val source = web.defaultPacedSource(gaps)
        assertNull(source.coverFor(query))
        assertEquals(CoverOutcome.RATE_LIMITED, source.outcomeForChecks)
        assertEquals(web.asked.size - 1, gaps.size)
    }

    @Test
    fun `the spacing is a check's own when a check says there is none`() {
        // A check that measured the pacing by living through it would spend eleven seconds on one cover. The
        // waiting is injectable for that, and only for that: the phone's own source keeps the gap.
        val web = webOf(front = CoverAnswer(200, picture, null))
        val gaps = mutableListOf<Long>()
        val source = MusicBrainzCoverSource(
            userAgent = MusicBrainz.userAgentFor("3.5"),
            open = web::open,
            pacingMs = 0,
            pause = { millis -> gaps.add(millis) },
        )
        assertArrayEquals(picture, source.coverFor(query))
        assertTrue("no gap was asked for", gaps.isEmpty())
    }

    @Test
    fun `the limit the source keeps is the one MusicBrainz publishes`() {
        // One request a second is the service's stated limit; the gap the source keeps is over it, so a
        // chain of asks is a chain a server can answer.
        assertEquals(MusicBrainz.PACING_MS, MusicBrainzCoverSource.DEFAULT_PACING_MS)
        assertTrue("over a second", MusicBrainz.PACING_MS >= 1_000)
        assertTrue("and not so long a cover goes unfetched", MusicBrainz.PACING_MS <= 2_000)
    }

    @Test
    fun `the user agent names this app, its build, and a place to reach them`() {
        assertEquals("yt-msd-phone/9.9 (https://github.com/therealMKD/yt-msd)", MusicBrainz.userAgentFor("9.9"))
        assertEquals(MusicBrainz.userAgentFor("9.9"), MusicBrainz.withUserAgent("9.9"))
        assertTrue(MusicBrainz.USER_AGENT.startsWith("yt-msd-phone/"))
        assertTrue(MusicBrainz.USER_AGENT.contains("https://github.com/therealMKD/yt-msd"))
        // MusicBrainz answers 503 to a caller that arrives unnamed, and 429 to one that has asked too much.
        assertTrue(MusicBrainz.isRateLimited(MusicBrainz.RATE_LIMITED))
        assertTrue(MusicBrainz.isRateLimited(MusicBrainz.SERVICE_UNAVAILABLE))
        assertFalse(MusicBrainz.isRateLimited(200))
        assertFalse(MusicBrainz.isRateLimited(404))
    }
}

