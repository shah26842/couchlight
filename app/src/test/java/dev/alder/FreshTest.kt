package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Shows with new episodes in Home's line of titles to go on with. */
class FreshTest {
    @Test fun whatIsHiddenIsInTheAccountToo() {
        val film = Library.newItem("tt5", "movie", "A Film", null)
        val show = show()
        val fresh = Fresh("tt1:2:1", 2, 1, true, 2, "2026-12-20", "2026-12-27", 2)
        val here = JSONObject().put("tt5", JSONObject().put("name", "A Film").put("timeOffset", 60_000L))
            .put("tt1", fresh.hide(JSONObject().put("name", "tt1").put("timeOffset", 0L), show))
        val (known, unsaved) = Library.hidden(listOf(film, show), here)
        assertEquals("from before, or saved by this TV alone", setOf("couchlight:hidden:movie:tt5", "couchlight:hidden:series:tt1"), unsaved.map { it.optString("_id") }.toSet())
        assertEquals(2, known.length())
        assertTrue("in none of Stremio's lists", unsaved.all { it.optString("type") == "other" } && Library.continueWatching(unsaved).isEmpty())

        val account = listOf(film, show) + unsaved.map { JSONObject(it.toString()) }
        val (elsewhere, none) = Library.hidden(account, JSONObject()) // a new TV
        assertEquals(emptyList<JSONObject>(), none)
        assertEquals(60_000L, elsewhere.getJSONObject("tt5").optLong("timeOffset"))
        assertFalse(elsewhere.getJSONObject("tt5").has("season"))
        assertTrue(fresh.hidden(elsewhere.getJSONObject("tt1"), show))
        assertFalse("the next season", fresh.copy(upTo = 3).hidden(elsewhere.getJSONObject("tt1"), show))
        assertFalse("watched again", fresh.hidden(elsewhere.getJSONObject("tt1"), show(watched = "2026-12-28")))

        val putBack = listOf(film, show) + Library.hiddenItem("series", "tt1", elsewhere.getJSONObject("tt1"), false) + unsaved.filter { "tt5" in it.optString("_id") }
        val (left, nothing) = Library.hidden(putBack, elsewhere) // put back on one TV: the other one's list follows
        assertEquals(listOf("tt5"), left.keys().asSequence().toList())
        assertEquals(emptyList<JSONObject>(), nothing)
    }

    private fun video(season: Int, episode: Int, day: String) = Video("tt1:$season:$episode", "", season, episode, null, null, "${day}T08:00:00.000Z")
    private fun show(id: String = "tt1", watched: String = "2026-06-01") = Library.newItem(id, "series", id, null).also {
        it.state.put("timesWatched", 3).put("lastWatched", "${watched}T20:00:00.000Z")
    }
    private fun on(day: String): (String?) -> Boolean = { it!! <= "${day}T23" }
    private fun gist(show: JSONObject, videos: List<Video>, today: String): Gist {
        val meta = Meta(JSONObject().put("id", "tt1").put("type", "series").put("videos", org.json.JSONArray(videos.map {
            JSONObject().put("id", it.id).put("season", it.season).put("episode", it.episode).put("released", it.released)
        })))
        return Gist.of(show, meta, 5, on(today))
    }

    @Test fun aSeasonThatCameOutSince() {
        val old = listOf(video(1, 1, "2026-05-01"), video(1, 2, "2026-05-08"))
        val videos = old + video(2, 1, "2026-12-20") + video(2, 2, "2026-12-27") + video(2, 3, "2027-01-03")
        val show = show().also { s -> old.forEach { Library.markWatched(s, videos, it.id) } }
        assertNull(gist(show, videos, "2026-12-19").fresh)
        val fresh = gist(show, videos, "2026-12-28").fresh!!
        assertEquals(Fresh("tt1:2:1", 2, 1, true, 2, "2026-12-20T08:00:00.000Z", "2026-12-27T08:00:00.000Z", 2), fresh)
        assertEquals("kept as it is", fresh, Gist.from(JSONObject(gist(show, videos, "2026-12-28").json().toString()))!!.fresh)
    }

    /** Two episodes watched, and the third isn't out yet: it's nowhere until its day, and new from then on. */
    @Test fun theNextEpisodeOfAShowThatGoesOn() {
        val videos = listOf(video(1, 1, "2026-12-13"), video(1, 2, "2026-12-20"), video(1, 3, "2026-12-27"))
        val show = show(watched = "2026-12-21").also { s ->
            videos.take(2).forEach { Library.markWatched(s, videos, it.id) }
            s.state.put("video_id", "tt1:1:3").put("timeOffset", 1) // as Stremio leaves it after the second one
        }
        fun continuing(today: String) = Library.continueWatching(listOf(show)) { _, id -> !on(today)(videos.first { it.id == id }.released) }
        assertTrue(continuing("2026-12-26").isEmpty())
        val before = gist(show, videos, "2026-12-26")
        assertNull(before.fresh)
        assertTrue(before.fits(show, on("2026-12-26")))
        assertFalse("the index looks again on that day", before.fits(show, on("2026-12-27")))
        val fresh = gist(show, videos, "2026-12-27").fresh!!
        assertEquals(listOf("tt1:1:3", 1, false), listOf(fresh.videoId, fresh.count, fresh.opens))
        assertEquals("there once", listOf(show), Fresh.join(continuing("2026-12-27"), listOf(show to fresh)))
    }

    @Test fun anIndexFromBeforeIsWorkedOutAgain() {
        val show = show()
        val old = gist(show, emptyList(), "2026-12-28").json().put("s", "NEW").put("e", org.json.JSONArray(listOf(2, 1)))
        assertFalse(Gist.from(old)!!.fits(show) { true })
    }

    private fun new(id: String, latest: String, watched: String = "2026-01-01") = show(id, watched) to Fresh("$id:2:1", 2, 1, true, 1, latest, latest, 2)

    @Test fun threeAreUpFrontAndTheOthersStandByTheirDay() {
        val going = listOf("a" to "2026-12-26", "b" to "2026-12-20", "c" to "2026-11-01").map { (id, day) -> show(id, day) }
        val news = listOf(new("n1", "2026-10-01"), new("n2", "2026-12-24"), new("n3", "2026-12-27"), new("n4", "2026-11-20"), new("n5", "2026-12-10"))
        fun ids(list: List<JSONObject>) = list.map { it.optString("_id") }
        assertEquals(listOf("a", "n3", "n2", "n5", "b", "n4", "c", "n1"), ids(Fresh.join(going, news)))
        assertEquals(going, Fresh.join(going, emptyList()))
        assertEquals(listOf("n3", "n2", "n5", "n4", "n1"), ids(Fresh.join(emptyList(), news)))
        // One that is there already isn't there twice; the one watched last stays first.
        assertEquals(listOf("a", "b", "c"), ids(Fresh.join(going, listOf(new("a", "2026-12-27"), new("b", "2026-12-25")))))
    }

    @Test fun hiddenUntilTheNextSeasonOrUntilItsWatched() {
        val (show, fresh) = new("n", "2026-12-24")
        val mark = fresh.hide(JSONObject(), show)
        assertFalse(fresh.hidden(null, show))
        assertFalse("taken off while it was being watched", fresh.hidden(JSONObject().put("timeOffset", 5), show))
        assertTrue(fresh.hidden(mark, show))
        assertTrue("another episode of that season", fresh.copy(count = 2, latest = "2026-12-31").hidden(mark, show))
        assertFalse("the next season", fresh.copy(count = 9, upTo = 3).hidden(mark, show))
        show.state.put("lastWatched", "2026-12-25T10:00:00.000Z")
        assertFalse("watched since", fresh.hidden(mark, show))
    }

    @Test fun daysGoByTheCalendarOfTheTv() {
        val zone = TimeZone.getTimeZone("Europe/Berlin")
        val now = WatchNext.parseIsoTimestamp("2026-12-28T23:30:00Z") // half past midnight there
        assertEquals(listOf(0, 1, 6), listOf("2026-12-29", "2026-12-28T08:00:00.000Z", "2026-12-23").map { daysSince(it, now, zone) })
        assertEquals("out a little early", 0, daysSince("2026-12-30", now, zone))
        assertNull(daysSince("", now, zone))
    }
}
