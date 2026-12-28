package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStageTest {

    @Test
    fun aTagStandsOnlyBeforeARating() {
        assertEquals(listOf(17..20), tagsIn("Drama, Mystery · IMDb 8.6 · Ends 20:21"))
        assertEquals(listOf(0..3, 11..20), tagsIn("IMDb 8.7 · Letterboxd 3.9"))
        assertEquals(emptyList<IntRange>(), tagsIn("IMDb · Drama"))
    }

    /** The open app has its icon's own colour; a white, grey or black icon has none to give. */
    @Test
    fun anAppIsKnownByTheColourOfItsIcon() {
        fun icon(vararg parts: Pair<Int, Int>) = parts.flatMap { (color, count) -> List(count) { color } }.toIntArray()
        val white = 0xFFFFFFFF.toInt(); val black = 0xFF000000.toInt(); val red = 0xFFE50914.toInt(); val green = 0xFF1DB954.toInt()
        assertEquals(red, iconColor(icon(black to 700, red to 300)))
        assertEquals(green, iconColor(icon(white to 500, green to 500, 0x00FF0000 to 900))) // what isn't there doesn't count
        assertEquals(null, iconColor(icon(white to 600, black to 400)))
        assertEquals(null, iconColor(icon(white to 990, red to 10)))
        assertEquals(SearchLook.LIGHT, wordsOn(red))
        assertEquals(SearchLook.INK, wordsOn(green))
        assertTrue(luminance(iconColor(icon(0xFF00004A.toInt() to 100))!!) > .02f) // a very dark one gets lighter
    }
    /** The shelf stays still while everything on it fits; then it follows, and stops with its end in view. */
    @Test fun shelfMovesOnlyAsFarAsItsEnd() {
        fun shift(at: Int, count: Int) = shelfShift(at, count, step = 82, open = 320, room = 828)
        assertEquals(listOf(0, 0, 0, 0, 0), (0..4).map { shift(it, 5) })
        assertEquals(0, shift(0, 20))
        assertEquals(82, shift(1, 20))
        assertEquals(320 + 19 * 82 - 828, shift(19, 20))
        assertEquals(shift(19, 20), shift(18, 20))
        assertEquals(0, shift(0, 0))
    }

    /** The name of the next row waits at the foot of the page, and goes to the top with its own; the one after that comes in below. */
    @Test fun aRowsNameLeadsToItsPage() {
        fun at(away: Float) = nameAt(away, top = 45f, foot = 515f, page = 540f)
        assertEquals(listOf(515f, 280f, 45f, -495f), listOf(1f, .5f, 0f, -1f).map(::at))
        assertEquals("below the screen", 1055f, at(2f), .01f)
    }

    /** The end of a row shows: fewer slices are left, and none after the last title. */
    @Test fun aRowRunsOut() {
        assertEquals(listOf(2, 2, 2, 1, 0), (0..4).map { slicesAfter(it, 5) })
        assertEquals(0, slicesAfter(0, 1))
        assertEquals(0, slicesAfter(0, 0))
    }

    @Test fun fiveAppsStayWhereTheyAreAndMoreOfThemSlide() {
        assertEquals(listOf(1, 4, 5, 4, 4), listOf(1, 4, 5, 6, 16).map(::wholeCircles))
        assertEquals(listOf(0, 0, 0, 0, 0), (0..4).map { firstCircle(it, 5, 5) })
        assertEquals(listOf(0, 0, 0, 1, 2, 3, 4, 5, 6, 6), (0..9).map { firstCircle(it, 10, 4) })
        assertEquals(0, firstCircle(2, 3, 3))
    }

    @Test fun aFaceStaysClearOfTheEdges() {
        assertEquals(312f, startOf(1296f, 1920f, null), .5f)
        assertEquals("a face in the middle moves nothing", 312f, startOf(1296f, 1920f, .5f), .5f)
        val left = startOf(1296f, 1920f, .1f)
        assertEquals("as far as the picture goes", 0f, left, .5f)
        val right = startOf(1296f, 1920f, .8f)
        assertTrue(.8f * 1920 - right <= 1296 * .84f + 1)
        assertEquals("nothing to move when all of it shows", 0f, startOf(1920f, 1920f, .9f), .5f)
    }

    @Test fun theBestFaceFillsTheCut() {
        val fills = Seen(.5f, .3f, .07f, .5f)
        assertTrue("a face in a crowd says less", worth(fills) > worth(Seen(.5f, .3f, .01f, .5f)))
        assertTrue("one wider than the cut loses its sides", worth(fills) > worth(Seen(.5f, .3f, .2f, .5f)))
        assertTrue("one at the foot is under the words", worth(fills) > worth(Seen(.5f, .8f, .07f, .5f)))
    }

    @Test fun aCutIsReadBackAsItWasKept() {
        for (cut in listOf(Cut("https://image.tmdb.org/t/p/original/a|b.jpg", .25f, .3f, .75f), Cut("https://x/y.jpg", .5f))) assertEquals(cut, Cut.read(cut.save()))
        assertNull(Cut.read("nonsense"))
        assertNull(Cut.read(".5|.5||"))
    }

    @Test fun shadesGoFromStopToStop() {
        val stops = arrayOf(0f to 255, .5f to 51, 1f to 0)
        assertEquals(1f, shadeAt(0f, *stops), .001f)
        assertEquals(.6f, shadeAt(.25f, *stops), .001f)
        assertEquals(.2f, shadeAt(.5f, *stops), .001f)
        assertEquals(0f, shadeAt(1.4f, *stops), .001f)
    }

    @Test fun onlyPostersWithoutWordsAreCut() {
        val json = org.json.JSONObject("""{"images":{"posters":[{"file_path":"/en.jpg","iso_639_1":"en"},{"file_path":"/plain.jpg","iso_639_1":null}]}}""")
        assertEquals(listOf("https://image.tmdb.org/t/p/original/plain.jpg"), postersIn(json))
        assertEquals(emptyList<String>(), postersIn(org.json.JSONObject("{}")))
    }

    /** One step to the right: the open poster goes behind the next one and covers the one that was there. To the left it's the reverse. */
    @Test
    fun thePostersGoOnAPileAndComeBackFromIt() {
        val on = (3..5).map { dealt(it, 5, top = it == 4) }
        assertEquals(listOf(1f, 1f, 0f), on.map { it.place })
        assertEquals(listOf(false, true, true), on.map { it.stays })
        assertEquals(on, on.sortedBy { it.layer })
        assertTrue(on.all { it.seen == 1f }) // nothing fades, so nothing flashes
        val back = (3..5).map { dealt(it, 4, top = it == 5) }
        assertEquals(listOf(1f, 0f, -1f), back.map { it.place })
        assertEquals(listOf(true, true, false), back.map { it.stays })
        assertEquals(back, back.sortedBy { it.layer })
        assertEquals(0f, dealt(9, 4, top = false).seen) // far back at once: what was behind the open one goes
    }

    @Test
    fun aPictureSetsOffGentlyAndGetsThereInTime() {
        assertEquals(0f, setOff(0f), 0f)
        assertEquals(1f, setOff(1f), .0001f)
        val steps = (0..100).map { setOff(it / 100f) }.zipWithNext { a, b -> b - a }
        assertTrue(steps.first() < steps.last() / 10) // hardly moves at first
        assertTrue(steps.zipWithNext().all { (a, b) -> b >= a - .0001f }) // and never slows down
    }
}
