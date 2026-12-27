package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStageTest {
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

    /** The end of a row shows: fewer slices are left, and none after the last title. */
    @Test fun aRowRunsOut() {
        assertEquals(listOf(3, 3, 2, 1, 0), (0..4).map { slicesAfter(it, 5) })
        assertEquals(0, slicesAfter(0, 1))
        assertEquals(0, slicesAfter(0, 0))
    }

    @Test fun sixAppsStayWhereTheyAreAndMoreOfThemSlide() {
        assertEquals(listOf(0, 0, 0, 0, 0, 0), (0..5).map { firstCircle(it, 6, 6) })
        assertEquals(listOf(0, 0, 0, 0, 0, 1, 2, 3, 4, 4), (0..9).map { firstCircle(it, 10, 6) })
        assertEquals(0, firstCircle(2, 3, 6))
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
}
