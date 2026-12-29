package dev.alder

import dev.alder.NextReady.Link
import dev.alder.NextReady.Step
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The next episode's source, found and tried while this one plays. */
class NextReadyTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val gb = 1_000_000_000L
    private fun stream(name: String = "Show.S01E02.1080p.WEB-DL") = Stream.from(JSONObject().put("name", name).put("url", "https://a.b/$name")
        .put("behaviorHints", JSONObject().put("videoSize", 2 * gb)))!!
    private fun ready(at: Long = now, whole: Boolean = true, streams: List<Stream> = listOf(stream())) = NextReady.Ready("me", "tt1:1:2", at, streams, whole)

    @After fun forget() { NextReady.ready = null }

    @Test fun firstItLooksForSourcesAndTheLinkIsTriedOnlyShortlyBefore() {
        assertEquals(Step.FIND, NextReady.need(null, soon = false, now))
        assertNull("found, and there's time", NextReady.need(ready(), soon = false, now + 20 * minute))
        assertEquals(Step.CHECK, NextReady.need(ready(), soon = true, now + 40 * minute))
        assertEquals("the viewer went straight to the end", Step.FIND, NextReady.need(null, soon = true, now))
    }

    @Test fun aLinkThatWasTriedIsLeftAloneForAWhile() {
        val tried = ready().copy(checked = stream(), tryAt = now + 30 * minute)
        assertNull(NextReady.need(tried, soon = true, now + 10 * minute))
        assertEquals("a long pause", Step.CHECK, NextReady.need(tried, soon = true, now + 31 * minute))
        assertEquals("paused overnight: the add-ons are asked again", Step.FIND, NextReady.need(tried, soon = true, now + 9 * 60 * minute))
        assertEquals("the TV's clock was set back", Step.FIND, NextReady.need(tried, soon = true, now - minute))
    }

    @Test fun whatALinkAnswers() {
        fun link(code: Int, type: String? = "video/x-matroska", length: Long = 2 * gb, size: Long = 2 * gb) = NextReady.linkOf(code, type, length, size)
        assertEquals(Link.WORKS, link(206))
        assertEquals("the whole file, for a server without ranges", Link.WORKS, link(200))
        assertEquals("no length, no type", Link.WORKS, link(206, null, 0))
        assertEquals("an add-on that gives no size", Link.WORKS, link(206, size = 0))
        assertEquals("a size that's rounded", Link.WORKS, link(206, length = 1_870_000_000))
        assertEquals("a clip in place of the file", Link.GONE, link(206, "video/mp4", 4_000_000))
        assertEquals("a page that says no", Link.GONE, link(200, "text/html; charset=utf-8", 900))
        assertEquals(Link.GONE, link(200, "application/json", 90))
        for (code in listOf(401, 403, 404, 410, 451)) assertEquals("$code", Link.GONE, link(code))
        // Nothing about the link itself: it's tried again later.
        for (code in listOf(408, 416, 429, 500, 502, 503)) assertEquals("$code", Link.NO_ANSWER, link(code))
    }

    @Test fun anAddOnThatDidNotAnswerMayBeTheBestOne() {
        assertTrue(ready().usable)
        assertFalse("nothing found", ready(streams = emptyList()).usable)
        assertFalse(ready(whole = false).usable)
        assertTrue("asked twice, and the link works", ready(whole = false).copy(checked = stream()).usable)
    }

    @Test fun onlyForThisEpisodeAndThisProfileAndNotForever() {
        NextReady.ready = ready()
        assertNotNull(NextReady.of("me", "tt1:1:2", now + 50 * minute))
        assertNull("another episode from the list", NextReady.of("me", "tt1:1:5", now))
        assertNull("another profile", NextReady.of("you", "tt1:1:2", now))
        assertNull("too old", NextReady.of("me", "tt1:1:2", now + 4 * 60 * minute))
    }

    @Test fun theyAreTakenOnce() {
        NextReady.ready = ready(at = System.currentTimeMillis())
        assertNull(NextReady.take("me", "tt1:1:1"))
        assertNotNull("not lost to another episode", NextReady.take("me", "tt1:1:2"))
        assertNull("they failed, so it's searched as usual", NextReady.take("me", "tt1:1:2"))
    }
}
