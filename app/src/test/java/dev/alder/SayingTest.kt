package dev.alder

import org.json.JSONObject
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Discover and My library: the sentence that says what they show, and where the wall and the river put their pictures. */
class SayingTest {
    private fun word(id: String, vararg choices: String, at: Int = 0, open: Int = -1) = Word(id, choices.toList(), at, open)
    private val wide = { part: Part -> part.text.length * .5f } // as if each letter were half as wide as high

    // ---------- the sentence ----------

    @Test fun aChoiceHasQuietWordsAroundIt() {
        assertEquals(listOf("", "movies", ""), partsOf("movies"))
        assertEquals(listOf("from", "the 2010s", ""), partsOf("from |the 2010s"))
        assertEquals(listOf("", "2024", "की"), partsOf("|2024| की"))
    }

    @Test fun theSentenceStartsWithACapitalAndSkipsWhatLimitsNothing() {
        val parts = partsOf(listOf(word("sort", "popular"), word("kind", "movies"), word("genre", "of |any genre", "comedy", open = 0)))
        assertEquals("Popular movies of any genre", parts.joinToString(" ") { it.text })
        assertEquals("Popular movies", parts.filter { !it.loose }.joinToString(" ") { it.text })
        assertEquals("À voir", "à voir".capital())
    }

    @Test fun wordsGoToTheNextLineWithTheirQuietOnes() {
        val parts = partsOf(listOf(word("sort", "popular"), word("time", "from |any year"), word("service", "on |any service")))
        val set = setWords(parts, wide, listOf(10f), room = 85f)
        assertEquals(3, set.lines)
        assertEquals(0, set.spots.getValue("sort.1").line)
        assertEquals(1, set.spots.getValue("time.0").line) // "from" would fit, but not with its word
        assertEquals(1, set.spots.getValue("time.1").line)
        assertEquals(set.spots.getValue("service.0").line, set.spots.getValue("service.1").line)
        assertTrue(set.spots.values.all { it.x >= 0 && it.x + it.wide <= 85f })
    }

    @Test fun theLettersAreSmallerWhenItWouldTakeAFourthLine() {
        val parts = partsOf(List(6) { word("w$it", "abcdefghij") })
        assertEquals(10f, setWords(parts, wide, listOf(20f, 10f), room = 110f).size)
        assertEquals(20f, setWords(parts, wide, listOf(20f, 10f), room = 230f).size)
    }

    @Test fun aCommaStaysWithTheWordBeforeIt() {
        val parts = partsOf(listOf(word("kind", "movies"), word("sort", ", |newest first")))
        val spots = setWords(parts, wide, listOf(10f), room = 400f).spots
        val kind = spots.getValue("kind.1"); val comma = spots.getValue("sort.0")
        assertEquals(kind.x + kind.wide, comma.x, .001f)
        assertTrue(spots.getValue("sort.1").x > comma.x + comma.wide)
    }

    @Test fun theWordInUseHasAirAroundIt() {
        val parts = partsOf(listOf(word("a", "one"), word("b", "two"), word("c", "three")))
        val rest = setWords(parts, wide, listOf(10f), 400f).spots; val used = setWords(parts, wide, listOf(10f), 400f, use = "b").spots
        assertEquals(rest.getValue("b.1").x + 2f, used.getValue("b.1").x, .001f)
        assertEquals(rest.getValue("c.1").x + 4f, used.getValue("c.1").x, .001f)
    }

    @Test fun readFromTheRightTheFirstWordIsAtTheRight() {
        val parts = partsOf(listOf(word("a", "one"), word("b", "two")))
        val there = setWords(parts, wide, listOf(10f), 400f).spots; val back = setWords(parts, wide, listOf(10f), 400f, back = true).spots
        assertEquals(there.getValue("b.1").x, back.getValue("a.1").x, .001f)
        assertEquals(0f, back.getValue("b.1").x, .001f)
    }

    @Test fun choicesFadeWithTheirDistance() {
        assertEquals(1f, rollFade(0f), 0f)
        assertEquals(.775f, rollFade(.5f), .001f)
        assertEquals(0f, rollFade(3f), 0f)
        assertEquals(1f, dip(0f, .1f, .5f), 0f)
        assertEquals(0f, dip(.3f, .1f, .5f), 0f)
        assertEquals(1f, dip(1f, .1f, .5f), 0f)
    }

    @Test fun eachLanguageHasItsOwnOrder() {
        val words = mapOf("sort" to Choices("sort", listOf("popular" to 1), 1), "kind" to Choices("kind", listOf("movies" to 1, "shows" to 2), 2))
        assertEquals(listOf("sort", "kind"), inOrder("sort genre kind", words).map { it.id })
        assertEquals(listOf("kind", "sort"), inOrder("kind time sort", words).map { it.id })
        assertEquals(1, inOrder("kind", words).single().at)
        assertEquals(0, Choices("kind", listOf("movies" to 1), 7).word.at) // no longer there
    }

    @Test fun timesGoFromThisYearBack() {
        val times = timesUntil(2026)
        assertEquals(null to null, times.first())
        assertEquals(null to 2026, times[1])
        assertEquals(null to 2020, times[7])
        assertEquals(2020 to null, times[8])
        assertEquals(1970 to null, times[13])
        assertEquals(0 to null, times.last())
    }

    @Test fun genresAreWordsOfTheSentence() {
        assertEquals("science fiction", genreInSentence("Science Fiction", "en"))
        assertEquals("TV", genreInSentence("TV Movie", "en"))
        assertEquals("Komödie", genreInSentence("Komödie", "de"))
    }

    @Test fun theViewersLanguageComesFirst() {
        val all = listOf("xx" to "No Language", "sm" to "Samoan", "en" to "English", "fr" to "French", "ko" to "Korean")
        assertEquals(listOf("fr", "en", "ko", "sm"), languagesInOrder(all, "fr").map { it.first })
    }

    // ---------- the wall ----------

    private val wall = WallShape(4, 222f, 125f, 378f, 213f)

    @Test fun withNothingChosenEveryPictureIsTheSame() {
        val cell = wall.cell(5, -1)
        assertEquals(listOf(222f, 125f, 222f, 125f), listOf(cell.x, cell.y, cell.w, cell.h))
        assertEquals(0, wall.gone(-1, 40))
    }

    @Test fun aRowIsAsWideWithAnOpenPictureInIt() {
        for (open in 4..7) {
            val row = (4..7).map { wall.cell(it, open) }
            assertEquals(0f, row.first().x, .01f)
            row.zipWithNext().forEach { (a, b) -> assertEquals(a.x + a.w, b.x, .01f) }
            assertEquals(4 * 222f, row.last().run { x + w }, .01f)
        }
    }

    @Test fun theOpenPictureCoversAsMuchAboveAsBelow() {
        val open = wall.cell(5, 5)
        assertEquals(125f - 44f, open.y, .01f)
        assertEquals(250f + 44f, open.y + open.h, .01f)
        assertEquals(250f, wall.cell(9, 5).y, .01f)
    }

    @Test fun theFirstRowMakesRoomDownwards() {
        assertEquals(0f, wall.cell(1, 1).y, .01f)
        assertEquals(125f + 44f, wall.cell(0, 1).h, .01f)
        assertEquals(125f + 44f, wall.cell(4, 1).y, .01f)
        assertEquals(wall.cell(4, 1).y + 44f, wall.cell(1, 1).run { y + h }, .01f)
    }

    @Test fun leftAndRightReadTheWallLikeAPage() {
        fun step(code: Int, place: Int) = wall.step(code, place, 10)
        assertEquals("along the row", 2, step(KeyEvent.KEYCODE_DPAD_RIGHT, 1))
        assertEquals("on to the next row", 4, step(KeyEvent.KEYCODE_DPAD_RIGHT, 3))
        assertEquals("and back to the one before", 3, step(KeyEvent.KEYCODE_DPAD_LEFT, 4))
        assertEquals("the last one is the end", 9, step(KeyEvent.KEYCODE_DPAD_RIGHT, 9))
        assertEquals("only the first one leads to the menu", null, step(KeyEvent.KEYCODE_DPAD_LEFT, 0))
    }

    @Test fun upAndDownStayInTheirColumn() {
        fun step(code: Int, place: Int) = wall.step(code, place, 10)
        assertEquals(5, step(KeyEvent.KEYCODE_DPAD_DOWN, 1))
        assertEquals(1, step(KeyEvent.KEYCODE_DPAD_UP, 5))
        assertEquals("a short last row", 9, step(KeyEvent.KEYCODE_DPAD_DOWN, 7))
        assertEquals("the end", 8, step(KeyEvent.KEYCODE_DPAD_DOWN, 8))
        assertEquals("the sentence is above", null, step(KeyEvent.KEYCODE_DPAD_UP, 2))
    }

    @Test fun theWallStopsAtItsLastRows() {
        assertEquals(0, wall.gone(5, 40))
        assertEquals(1, wall.gone(8, 40))
        assertEquals(7, wall.gone(39, 40))
        assertEquals(0, wall.gone(7, 8))
    }

    // ---------- the river ----------

    @Test fun moreRowsMakeSmallerPosters() {
        val river = river(listOf(1 to 1, 4 to 2, 0 to 3, 9 to 4), listOf(10f, 10f, 10f, 10f), high = 368f, gap = 8f, between = 28f)
        assertEquals(14, river.berths.size)
        assertEquals(listOf(294.4f, 180f, 86f), river.berths.distinctBy { it.rows }.map { it.h })
        river.berths.forEach { assertTrue(it.y >= 0 && it.y + it.h <= 368.01f && abs(it.w * 3 / 2 - it.h) < .01f) }
        assertEquals(listOf(0..0, 1..2, 3..4, 5..8, 9..12, 13..13), river.columns)
        assertEquals(0f, river.groups[2].w, 0f) // nobody's in it, and it takes no room
        assertEquals(river.groups[1].run { x + w } + 28f, river.groups[3].x, .01f)
        assertEquals(river.berths.last().run { x + w }, river.wide, .01f)
    }

    @Test fun aGroupIsAsWideAsItsName() {
        assertEquals(400f, river(listOf(1 to 4), listOf(400f), 368f, 8f, 28f).wide, .01f)
    }

    @Test fun theRemoteKeepsItsHeight() {
        val river = river(listOf(1 to 1, 4 to 2, 3 to 3), List(3) { 0f }, 368f, 8f, 28f)
        assertEquals(0, river.near(0, 300f))
        assertEquals(2, river.near(1, 300f))
        assertEquals(1, river.near(1, 50f))
        assertEquals(7, river.near(3, 330f))
        assertNull(river.near(4, 0f))
        assertNull(river.near(-1, 0f))
    }

    @Test fun anEmptyLibraryHasNoRiver() {
        val river = river(listOf(0 to 1, 0 to 2), listOf(9f, 9f), 368f, 8f, 28f)
        assertEquals(0f, river.wide, 0f)
        assertTrue(river.seen(0f, 900f).isEmpty())
    }

    @Test fun onlyWhatIsOnTheScreenIsLookedAt() {
        val river = river(listOf(1 to 1, 40 to 2, 0 to 3, 900 to 4), List(4) { 0f }, 368f, 8f, 28f)
        for (from in listOf(-500f, 0f, 170f, 1000f, 2_490f, 9_000f, 99_000f)) {
            val inSight = river.berths.indices.filter { i -> river.berths[i].run { x + w > from && x < from + 960 } }
            assertEquals(inSight, river.seen(from, from + 960).toList())
        }
    }

    @Test fun aLongGroupTakesMoreRows() {
        // New episodes, going on, not started, watched.
        assertEquals(listOf(1, 2, 3, 4), Stand.rowsFor(listOf(3, 5, 10, 30)))
        assertEquals(listOf(2, 3, 3, 4), Stand.rowsFor(listOf(90, 90, 90, 1500)))
        // The first that has any is the largest, and it never gets larger to the side.
        assertEquals(1, Stand.rowsFor(listOf(0, 3, 10, 30))[1])
        assertEquals(1, Stand.rowsFor(listOf(0, 0, 4, 30))[2])
        assertEquals(4, Stand.rowsFor(listOf(0, 0, 0, 2))[3])
        assertEquals(3, Stand.rowsFor(listOf(0, 40, 2, 0))[2])
    }

    // ---------- where the viewer is ----------

    private val episodes = (1..4).map { Video("tt1:1:$it", "", 1, it, null, null, "2026-0$it-01T00:00:00.000Z") }
    private fun show(seen: List<Int>, last: String = "2026-04-02T00:00:00.000Z", offset: Long = 0) = Library.newItem("tt1", "series", "Show", null).also { item ->
        if (seen.isNotEmpty()) Library.setWatched(item, episodes, seen.map { "tt1:1:$it" }.toSet())
        item.getJSONObject("state").put("timesWatched", seen.size.coerceAtMost(1)).put("lastWatched", last).put("timeOffset", offset)
            .put("video_id", if (offset > 0) "tt1:1:${seen.size + 1}" else JSONObject.NULL).put("duration", 1_000_000)
    }
    private fun stand(item: JSONObject, videos: List<Video> = episodes) = Library.stand(item, videos) { true }

    @Test fun whereAShowStands() {
        assertEquals(Stand.WAITING, stand(show(emptyList())))
        assertEquals(Stand.GOING, stand(show(emptyList(), offset = 500_000)))
        assertEquals(Stand.GOING, stand(show(listOf(1, 2))))
        assertEquals(Stand.WATCHED, stand(show(listOf(1, 2, 3, 4))))
        // Everything was watched there was, and then two more came.
        assertEquals(Stand.NEW, stand(show(listOf(1, 2), last = "2026-02-10T00:00:00.000Z")))
        assertEquals("tt1:1:3", Library.left(show(listOf(1, 2)), episodes) { true }.first().id)
    }

    @Test fun withoutItsEpisodesAShowsHistoryDecides() {
        assertEquals(Stand.WATCHED, stand(show(listOf(1, 2, 3, 4)), emptyList()))
        assertEquals(Stand.GOING, stand(show(listOf(1), offset = 1), emptyList()))
        assertEquals(Stand.WAITING, stand(show(emptyList()), emptyList()))
    }

    @Test fun theIndexSaysWhatTheDetailsSay() {
        val details = Meta(JSONObject().put("id", "tt1").put("type", "series").put("releaseInfo", "2026–").put("imdbRating", "8.1").put("genres", org.json.JSONArray(listOf("Drama", "Crime")))
            .put("videos", org.json.JSONArray(episodes.map { JSONObject().put("id", it.id).put("season", it.season).put("episode", it.episode).put("released", it.released) })))
        val march = { released: String? -> released.orEmpty() < "2026-03-15" }
        val entry = show(listOf(1, 2), last = "2026-02-10T00:00:00.000Z")
        val gist = Gist.from(JSONObject(Gist.of(entry, details, 5, march).json().toString()))!!
        assertEquals(listOf(Stand.NEW, "2026", listOf("Drama", "Crime"), 1, "8.1", "tt1:1:3", false, 5L), gist.run { listOf(stand, year, genres, seasons, rating, fresh?.videoId, seen, read) })
        assertTrue(gist.fits(show(listOf(1, 2), last = "2026-02-10T00:00:00.000Z"), march))
        assertFalse(gist.fits(show(listOf(1, 2, 3), last = "2026-02-10T00:00:00.000Z"), march)) // one more was watched
        assertFalse(gist.fits(entry) { true }) // the next episode came out
        assertNull(gist.after(entry, march)) // it takes the episodes to tell
    }

    @Test fun onlyABegunShowCanHaveNewEpisodes() {
        assertFalse(Library.begun(show(emptyList())))
        assertTrue(Library.begun(show(listOf(1))))
        assertTrue(Library.begun(show(emptyList(), offset = 500_000)))
        assertFalse(Library.begun(Library.newItem("tt2", "movie", "Film", null).also { Library.markTitleWatched(it) }))
    }

    @Test fun aFilmInTheIndexNeedsItsDetailsOnlyOnce() {
        val film = Library.newItem("tt2", "movie", "Film", null)
        val gist = Gist.of(film, Meta(JSONObject().put("id", "tt2").put("type", "movie").put("releaseInfo", "1999")), 7) { true }
        Library.markTitleWatched(film)
        assertFalse(gist.fits(film) { true })
        val after = gist.after(film) { true }!!
        assertTrue(after.fits(film) { true } && after.seen)
        assertEquals(listOf(Stand.WATCHED, "1999", 7L), listOf(after.stand, after.year, after.read))
    }

    @Test fun aShowThatGoesOnIsLookedUpMoreOften() {
        val day = 24 * 3600_000L
        fun old(year: String, days: Int, type: String = "series", stand: Stand = Stand.WATCHED) = Gist(stand, year = year, read = 1).old(Library.newItem("tt1", type, "", null), days * day)
        assertTrue(old("2026", 1))
        assertTrue("add-ons call a show over between two seasons too", old("2008–2013", 2))
        assertFalse(old("2008–2013", 2, stand = Stand.WAITING)); assertTrue(old("2008–2013", 8, stand = Stand.WAITING))
        assertFalse(old("1999", 8, "movie"))
    }

    @Test fun whereAFilmStands() {
        val film = Library.newItem("tt2", "movie", "Film", null)
        assertEquals(Stand.WAITING, stand(film, emptyList()))
        film.getJSONObject("state").put("timeOffset", 500_000).put("duration", 1_000_000)
        assertEquals(Stand.GOING, stand(film, emptyList()))
        Library.markTitleWatched(film)
        assertEquals(Stand.WATCHED, stand(film, emptyList()))
    }

    @Test fun theWordsChooseFromTheLibrary() {
        fun kept(id: String, type: String, year: String, genre: String, added: String, stand: Stand = Stand.WAITING) =
            Kept(Library.newItem(id, type, "Name $id", null), added, Gist(stand, year = year, genres = listOf(genre)))
        val all = listOf(kept("b", "movie", "1999", "Drama", "2026-01"), kept("a", "movie", "2015", "Comedy", "2026-03"), kept("c", "series", "2015–2019", "Drama", "2026-02"),
            kept("d", "movie", "2015", "Drama", "2026-02", Stand.WATCHED))
        assertEquals(listOf("a", "c", "b"), LibraryWish().groups(all).getValue(Stand.WAITING).map { it.id })
        assertEquals(listOf("a", "b", "c"), LibraryWish(byName = true).groups(all).getValue(Stand.WAITING).map { it.id })
        assertEquals(setOf("a", "d"), LibraryWish(movies = true, decade = 2010).groups(all).values.flatten().map { it.id }.toSet())
        assertEquals(setOf("c"), LibraryWish(movies = false, genre = "Drama").groups(all).values.flatten().map { it.id }.toSet())
        assertFalse(LibraryWish(year = 2015).fits(all[0]))
        assertEquals(listOf("Drama", "Comedy"), genresOf(all))
    }
}
