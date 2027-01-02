package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** New movies in the library that wait for something better than a recording from a cinema. */
class GoodSourcesTest {
    private fun ms(iso: String) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(iso)!!.time
    private val now = ms("2026-12-29T20:00")
    private val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 2160)
    private fun stream(name: String, gb: Double) = Stream.from(JSONObject().put("name", name).put("url", "https://a.b/c")
        .put("behaviorHints", JSONObject().put("videoSize", (gb * 1e9).toLong())))!!
    private fun film(id: String = "tt1", listed: Boolean = true) = Library.newItem(id, "movie", id, null).also { Library.setInList(it, listed) }

    @Test fun onlyMoviesOfTheLastThreeMonthsAreLookedFor() {
        fun age(out: String?, year: String? = "2026") = GoodSources.age(out, year, now)
        assertEquals(GoodSources.Age.NEW, age("2026-12-29T00:00:00.000Z"))
        assertEquals(GoodSources.Age.NEW, age("2026-10-01"))
        assertEquals("over three months", GoodSources.Age.OLD, age("2026-09-20"))
        assertEquals("years ago", GoodSources.Age.OLD, age("2021-12-20", "2021"))
        assertEquals("not out yet", GoodSources.Age.AHEAD, age("2027-01-15"))
        // An add-on that only says the year.
        assertEquals(GoodSources.Age.NEW, age(null))
        assertEquals(GoodSources.Age.NEW, age("", "2026"))
        assertEquals(GoodSources.Age.AHEAD, age(null, "2027"))
        assertEquals(GoodSources.Age.OLD, age(null, "2025"))
        assertEquals("last year is only just over", GoodSources.Age.NEW, GoodSources.age(null, "2026", ms("2027-02-01T12:00")))
        assertEquals(GoodSources.Age.OLD, age(null, null))
    }

    @Test fun onceADayWhileItWaitsAndNeverAgainAfter() {
        fun due(words: String?, age: GoodSources.Age = GoodSources.Age.NEW) = GoodSources.due(GoodSources.Known.of(words), age, now)
        assertTrue("new in the library", due(null))
        assertTrue("since yesterday", due("waiting 2026-12-28T21:00:00.000Z"))
        assertTrue("it was only waiting to come out", due("waiting"))
        assertFalse("today already, maybe on another TV", due("waiting 2026-12-29T08:00:00.000Z"))
        assertFalse(due("good 2026-12-01T08:00:00.000Z 2160"))
        assertFalse(due("there 2026-12-01T08:00:00.000Z"))
        assertTrue("said by the first rule", due("there"))
        for (age in listOf(GoodSources.Age.AHEAD, GoodSources.Age.OLD)) { assertFalse(due(null, age)); assertFalse(due("waiting", age)) }
    }

    @Test fun onlyWhatWasNotStarted() {
        assertTrue(GoodSources.counts(film()))
        assertFalse("not in the library", GoodSources.counts(film(listed = false)))
        assertFalse("watched", GoodSources.counts(film().also { it.state.put("timesWatched", 1) }))
        assertFalse("in the middle of it", GoodSources.counts(film().also { it.state.put("timeOffset", 60_000L) }))
        assertFalse("a show", GoodSources.counts(film().put("type", "series")))
    }

    @Test fun whatIsGoodEnough() {
        assertTrue(GoodSources.isGood(stream("Movie.2026.2160p.WEB-DL.HEVC", 18.0), tv))
        assertTrue(GoodSources.isGood(stream("Movie.2026.1080p.BluRay", 10.1), tv))
        assertFalse("was enough once", GoodSources.isGood(stream("Movie.2026.1080p.BluRay", 8.1), tv))
        assertFalse("too small", GoodSources.isGood(stream("Movie.2026.1080p.WEB-DL", 4.2), tv))
        assertFalse("nobody says how large", GoodSources.isGood(stream("Movie.2026.2160p.WEB-DL", 0.0), tv))
        assertFalse("large, but from a cinema", GoodSources.isGood(stream("Movie.2026.2160p.HDTS", 14.0), tv))
        assertFalse("not on this TV", GoodSources.isGood(stream("Movie.2026.2160p.WEB-DL.AV1", 14.0), tv))
        assertEquals(2160, GoodSources.best(listOf(stream("Movie 1080p BluRay", 11.0), stream("Movie 2160p WEB-DL", 15.0), stream("Movie 2160p CAM", 20.0)), tv))
        assertNull(GoodSources.best(listOf(stream("Movie CAM", 2.0)), tv))
    }

    @Test fun onlyAMovieThatWaitedComesUp() {
        val waiting = GoodSources.after(null, null, "2026-12-28T20:00:00.000Z")
        assertEquals("waiting 2026-12-28T20:00:00.000Z", waiting.toString())
        val good = GoodSources.after(waiting, 2160, "2026-12-29T20:00:00.000Z")
        assertEquals("good 2026-12-29T20:00:00.000Z 2160", good.toString())
        assertEquals(Fresh("tt1", 0, 0, false, 1, "2026-12-29T20:00:00.000Z", "2026-12-29T20:00:00.000Z", 0, 2160), GoodSources.fresh("tt1", good))
        val there = GoodSources.after(null, 2160, "2026-12-29T20:00:00.000Z")
        assertEquals("it had one when it was added", "there 2026-12-29T20:00:00.000Z", there.toString())
        assertNull(GoodSources.fresh("tt1", there))
        assertNull(GoodSources.fresh("tt1", waiting))
        for (known in listOf(waiting, good, there)) assertEquals(known, GoodSources.Known.of(known.toString()))
        assertNull(GoodSources.Known.of("something else"))
    }

    @Test fun noSourceIsTrustedBeforeAMovieCanBeHadDigitally() {
        fun age(out: String, digital: String?) = GoodSources.age(GoodSources.trusted(out, digital) ?: out, "2026", now)
        assertEquals("in cinemas since eleven days", GoodSources.Age.AHEAD, age("2026-12-18", null))
        assertEquals("digital next month", GoodSources.Age.AHEAD, age("2026-12-18", "2027-01-20T00:00:00.000Z"))
        assertEquals(GoodSources.Age.NEW, age("2026-12-18", "2026-12-28T00:00:00.000Z"))
        assertEquals("long enough ago to trust without a digital day", GoodSources.Age.NEW, age("2026-10-01", null))
        assertEquals("late to digital, still looked for", GoodSources.Age.NEW, age("2026-08-01", "2026-12-01"))
        assertTrue(GoodSources.recent("2026-08-01", now))
        assertFalse(GoodSources.recent("2024-08-01", now))
        assertNull(GoodSources.trusted("", null))
    }

    @Test fun theFirstDayAtHomeInAnyCountry() {
        val dates = JSONObject("""{"results":[
            {"iso_3166_1":"US","release_dates":[{"type":3,"release_date":"2026-10-01T00:00:00.000Z"},{"type":4,"release_date":"2026-11-20T00:00:00.000Z"}]},
            {"iso_3166_1":"FR","release_dates":[{"type":5,"release_date":"2026-11-10T00:00:00.000Z"},{"type":1,"release_date":"2026-09-01T00:00:00.000Z"}]}]}""")
        assertEquals("2026-11-10T00:00:00.000Z", Tmdb.firstAtHome(dates))
        assertNull(Tmdb.firstAtHome(JSONObject("""{"results":[{"release_dates":[{"type":3,"release_date":"2026-10-01T00:00:00.000Z"}]}]}""")))
    }

    @Test fun lookingAtItsSourcesCountsToo() {
        val store = TestPrefs()
        GoodSources.saw(store, "tt1", listOf(stream("Movie 2160p", 12.0)), true, tv)
        assertTrue("it doesn't wait", store.all.isEmpty())
        store.edit().putString("tt1", "waiting 2026-12-01T20:00:00.000Z").apply()
        GoodSources.saw(store, "tt1", emptyList(), whole = false, tv)
        assertEquals("an add-on didn't answer", "waiting 2026-12-01T20:00:00.000Z", store.all["tt1"])
        GoodSources.saw(store, "tt1", listOf(stream("Movie 2160p", 12.0)), whole = true, tv)
        assertEquals("the daily look decides", "waiting 2026-12-01T20:00:00.000Z", store.all["tt1"])
        GoodSources.saw(store, "tt1", listOf(stream("Movie 1080p", 4.0)), whole = true, tv)
        assertFalse("looked at today", GoodSources.open(GoodSources.Known.of(store.getString("tt1", null))))
    }

    @Test fun itStandsWithTheNewEpisodes() {
        val watched = Library.newItem("tt9", "series", "tt9", null).also { it.state.put("lastWatched", "2026-12-28T20:00:00.000Z") }
        val older = Library.newItem("tt8", "series", "tt8", null).also { it.state.put("lastWatched", "2026-12-20T20:00:00.000Z") }
        val movie = film()
        val fresh = GoodSources.fresh("tt1", GoodSources.Known(GoodSources.Kind.GOOD, "2026-12-29T20:00:00.000Z", 2160))!!
        assertEquals(listOf("tt9", "tt1", "tt8"), Fresh.join(listOf(watched, older), listOf(movie to fresh)).map { it.optString("_id") })
        val mark = fresh.hide(JSONObject(), movie)
        assertTrue("taken off the row, it stays off", fresh.hidden(mark, movie))
        assertFalse(fresh.hidden(null, movie))
    }

    @Test fun theDayItCameOutIsKept() {
        val meta = Meta(JSONObject("""{"id":"tt1","type":"movie","name":"A","released":"2026-12-18T00:00:00.000Z","releaseInfo":"2026"}"""))
        val gist = Gist.of(film(), meta, 5) { true }
        assertEquals("2026-12-18T00:00:00.000Z", gist.out)
        assertEquals(gist.out, Gist.from(JSONObject(gist.json().toString()))!!.out)
        assertEquals("its details don't say", "", Gist.of(film(), Meta(JSONObject("""{"id":"tt1","type":"movie","name":"A"}""")), 5) { true }.out)
        val before = Gist.from(gist.json().apply { remove("o") })!!
        assertNull("kept by an older version", before.out)
        assertEquals("2026-12-18", Gist.from(before.with(out = "2026-12-18").json())!!.out)
    }
}
