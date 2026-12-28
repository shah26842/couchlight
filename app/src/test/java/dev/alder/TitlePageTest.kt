package dev.alder

import dev.alder.HeroControlFocus.*
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitlePageTest {

    @Test
    fun resumeAtIsPassedOnOnlyWhenPositiveAndNotStartingOver() {
        assertFalse(shouldIncludeResumeAtExtra(resumeAt = 0L, startOver = false))
        assertFalse(shouldIncludeResumeAtExtra(resumeAt = -1L, startOver = false))
        assertFalse(shouldIncludeResumeAtExtra(resumeAt = 120_000L, startOver = true))
        assertTrue(shouldIncludeResumeAtExtra(resumeAt = 120_000L, startOver = false))
    }

    private fun order(resuming: Boolean = false, waiting: Boolean = false, sources: Boolean = true, trailer: Boolean = true, watched: Boolean = true, marks: Boolean = true) =
        dialOrder(resuming, waiting, sources, trailer, watched, marks)

    /** Beside Play is the trailer, and "Start over" once it's half watched. The other buttons stay where they are. */
    @Test
    fun resumingHasStartOverInsteadOfTheTrailer() {
        assertEquals(listOf(SOURCES, WATCHED, LIST, PLAY, TRAILER, LIKE, NOT_FOR_ME), order())
        assertEquals(listOf(SOURCES, WATCHED, LIST, PLAY, START_OVER, LIKE, NOT_FOR_ME), order(resuming = true))
    }

    @Test
    fun buttonsThatDoNothingAreNotThere() {
        assertEquals(listOf(WATCHED, LIST, PLAY, TRAILER, LIKE, NOT_FOR_ME), order(sources = false)) // Play opens the list itself
        assertEquals(listOf(SOURCES, WATCHED, LIST, PLAY), order(trailer = false, marks = false))
        assertEquals(listOf(LIST, PLAY, TRAILER, LIKE, NOT_FOR_ME), order(waiting = true, watched = false)) // before the premiere
    }

    /** What "Ends 20:50" on the main button is reckoned from. */
    @Test
    fun whatIsLeftComesFromTheFileOnceItWasOpenedAndElseFromTheUsualLength() {
        val minute = 60_000L
        assertEquals(155 * minute, msLeft(0, 0, "2h 35m"))
        assertEquals(49 * minute, msLeft(30 * minute, 0, "49 min")) // a new episode: the 30 minutes were another one's
        assertEquals(26 * minute, msLeft(52 * minute, 26 * minute, "49 min"))
        assertEquals(23 * minute, msLeft(0, 26 * minute, "49 min"))
        assertEquals(0, msLeft(0, 0, null))
        assertEquals(0, msLeft(0, 60 * minute, "49 min"))
    }

    @Test
    fun awardsAreReadFromTheLine() {
        assertEquals(Awards(6, 177, 299), awardsIn("Won 6 Oscars. 177 wins & 299 nominations total"))
        assertEquals(Awards(1, 69, 73), awardsIn("Won 1 Oscar. 69 wins & 73 nominations total"))
        assertEquals(Awards(0, 3, 14), awardsIn("3 wins & 14 nominations total"))
        assertEquals(Awards(0, 1, 0), awardsIn("1 win"))
        assertEquals(Awards(0, 5, 12), awardsIn("Nominated for 2 Oscars. 5 wins & 12 nominations total"))
        assertEquals(Awards(0, 0, 0), awardsIn(null))
        assertEquals(Awards(0, 0, 0), awardsIn("N/A"))
    }

    @Test
    fun stillsAreLargeWithoutWordsAndNotTooMany() {
        fun still(path: String, width: Int, language: String = "null") = """{"file_path":"$path","width":$width,"iso_639_1":$language}"""
        val details = JSONObject("""{"images":{"backdrops":[${listOf(still("/a.jpg", 3840), still("/small.jpg", 1200), still("/words.jpg", 1920, "\"en\""),
            still("/huge.jpg", 7680), still("/b.jpg", 1920)).joinToString(",")}]}}""")
        assertEquals(listOf("https://image.tmdb.org/t/p/original/a.jpg", "https://image.tmdb.org/t/p/original/b.jpg"), stillsIn(details))
        assertEquals(emptyList<String>(), stillsIn(JSONObject("{}")))
        assertEquals(listOf("https://image.tmdb.org/t/p/original/b.jpg"), stillsIn(details, skip = 1))
        assertEquals(8, stillsIn(JSONObject("""{"images":{"backdrops":[${(1..30).joinToString(",") { still("/$it.jpg", 1920) }}]}}""")).size)
    }

    /** A dark room with a light figure whose middle is at [x], as large as [size]. */
    private fun still(x: Float, size: Float, tone: Int = 0): IntArray = IntArray(ALIKE_W * ALIKE_H) { i ->
        val dx = (i % ALIKE_W - x) / size; val dy = (i / ALIKE_W - 9) / size
        fun c(v: Int) = v.coerceIn(0, 255)
        val figure = dx * dx + dy * dy < 1
        val red = if (figure) 200 - (dy * 60).toInt() else 20
        val blue = if (figure) 60 + (dx * 50).toInt() else 60
        (0xFF shl 24) or (c(red + tone) shl 16) or (c((red + blue) / 2 + tone) shl 8) or c(blue + tone)
    }

    @Test
    fun aFilmsTicketHasAnotherPictureThanThePage() {
        fun stripes(across: Int, down: Int) = IntArray(ALIKE_W * ALIKE_H) { i ->
            val light = if ((if (across > 0) i % ALIKE_W / across else 0) % 2 == (if (down > 0) i / ALIKE_W / down else 0) % 2) 220 else 20
            (0xFF shl 24) or (light shl 16) or (light shl 8) or light
        }
        val pictures = mapOf("art" to still(16f, 6f), "same" to still(16f, 7f), "wide" to stripes(16, 0), "low" to stripes(0, 9))
        fun second(stills: List<String>, more: List<String> = emptyList()) = secondPicture("art", stills, more) { pictures[it] }
        assertEquals("low", second(listOf("same", "wide"), listOf("gone", "same", "wide", "low"))) // one that never fills the page
        assertEquals("wide", second(listOf("wide", "same"), listOf("same"))) // or one of the page's, but not its first
        assertEquals("", second(listOf("same")))
        assertNull(secondPicture("gone", listOf("wide"), emptyList()) { pictures[it] })
    }

    @Test
    fun theSamePictureMovedEnlargedOrInAnotherToneIsRecognised() {
        val picture = still(16f, 6f)
        assertTrue(alike(picture, picture))
        assertTrue(alike(picture, still(16f, 6f, tone = 25)))
        assertTrue(alike(picture, still(24f, 6f)))
        assertTrue(alike(picture, still(16f, 7f)))
    }

    @Test
    fun differentPicturesStay() {
        val picture = still(16f, 6f)
        val stripes = IntArray(picture.size) { i -> if (i % ALIKE_W / 3 % 2 == 0) 0xFF104060.toInt() else 0xFFC0B080.toInt() }
        val sky = IntArray(picture.size) { i -> val v = 255 - i / ALIKE_W * 12; (0xFF shl 24) or (v / 2 shl 16) or (v * 3 / 4 shl 8) or v }
        for ((a, b) in listOf(picture to stripes, picture to sky, stripes to sky)) { assertFalse(alike(a, b)); assertFalse(alike(b, a)) }
        assertFalse(alike(picture, intArrayOf())) // one that couldn't be read
        assertFalse(alike(intArrayOf(), intArrayOf()))
        assertFalse(alike(IntArray(picture.size), IntArray(picture.size))) // nothing to see on either
    }

    /** An add-on's number for a show may belong to another one: what TMDB says is only used when it's about this show. */
    @Test
    fun anAnswerHasToBeAboutTheTitleItself() {
        assertTrue(isAbout(JSONObject("""{"id":1399,"external_ids":{"imdb_id":"tt0944947"}}"""), "tt0944947"))
        assertFalse(isAbout(JSONObject("""{"id":1399,"external_ids":{"imdb_id":"tt0944947"}}"""), "tt0903747"))
        assertFalse(isAbout(JSONObject("""{"id":1399,"external_ids":{"imdb_id":null}}"""), "tt0944947"))
        assertFalse(isAbout(JSONObject("{}"), "tt0944947"))
    }
}
