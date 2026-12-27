package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchedToLibraryTest {
    private fun film() = Library.newItem("tt1", "movie", "Film", null)
    private fun show() = Library.newItem("tt2", "series", "Show", null)
    private fun JSONObject.play(id: String, part: Double, disliked: Boolean = false) =
        Library.record(this, id, (100_000 * part).toLong(), 100_000L, (100_000 * part).toLong()) { disliked }

    @Test fun `a film goes in once it counts as watched`() {
        val film = film()
        film.play("tt1", 0.4)
        assertFalse(Library.inList(film))
        film.play("tt1", 0.5)
        assertTrue(Library.inList(film))
        assertFalse(film.optBoolean("temp"))
    }

    @Test fun `a disliked title stays out`() {
        val film = film()
        film.play("tt1", 0.9, disliked = true)
        assertEquals(1, film.state.optInt("timesWatched"))
        assertFalse(Library.inList(film))
        assertTrue(film.optBoolean("temp"))
    }

    @Test fun `a show goes in with its first episode, and stays out once taken out`() {
        val show = show()
        show.play("tt2:1:1", 0.9)
        assertTrue(Library.inList(show))
        Library.setInList(show, false)
        show.play("tt2:1:2", 0.9)
        assertEquals(2, show.state.optInt("timesWatched"))
        assertFalse(Library.inList(show))
    }

    @Test fun `watching a film again puts it back`() {
        val film = film()
        film.play("tt1", 0.9)
        Library.setInList(film, false)
        film.state.put("flaggedWatched", 0).put("timeWatched", 0)
        film.play("tt1", 0.9)
        assertTrue(Library.inList(film))
    }

    @Test fun `marking as watched counts, taking the mark away changes nothing`() {
        val film = film()
        Library.markTitleWatched(film)
        Library.addWatched(film, 0, disliked = false)
        assertTrue(Library.inList(film))
        Library.markTitleUnwatched(film)
        Library.addWatched(film, 1, disliked = false)
        assertTrue(Library.inList(film))
    }

    @Test fun `Not for me takes a title out and keeps its history`() {
        val film = film()
        film.play("tt1", 0.8)
        assertTrue(Library.setDisliked(film, true))
        assertFalse(Library.inList(film))
        assertEquals(1, film.state.optInt("timesWatched"))
        assertEquals(1, Library.continueWatching(listOf(film)).size)
        assertFalse(Library.setDisliked(film, true))
        assertTrue(Library.setDisliked(film, false))
        assertTrue(Library.inList(film))
        assertFalse(film.optBoolean("temp"))
        assertFalse("not watched, so it doesn't go in", Library.setDisliked(film(), false))
    }

    @Test fun `progress from before the library had loaded`() {
        fun merged(disliked: Boolean): JSONObject {
            val remote = film().put("_mtime", "2020-01-01T00:00:00.000Z")
            val local = film().put("alderProvisional", true)
            local.play("tt1", 0.9, disliked)
            return applyProgress(local, remote).also { assertEquals(local.optString("_mtime"), it.optString("_mtime")) }
        }
        assertTrue(Library.inList(merged(false)))
        assertFalse(Library.inList(merged(true)))
    }

    /** In Search a title has its check mark by the same rule as the eye on its page. */
    @Test fun `a film is seen once watched, a show when every episode that is out is`() {
        val film = film()
        assertFalse(Library.seen(null, emptyList()) { true })
        assertFalse(Library.seen(film, emptyList()) { true })
        film.play("tt1", 0.9)
        assertTrue(Library.seen(film, emptyList()) { true })

        fun video(season: Int, episode: Int, day: String) = Video("tt2:$season:$episode", "", season, episode, null, null, day)
        val videos = listOf(video(0, 1, "out"), video(1, 1, "out"), video(1, 2, "out"), video(1, 3, "later"))
        val show = show()
        assertFalse(Library.seen(show, videos) { it == "out" })
        Library.markWatched(show, videos, "tt2:1:1")
        assertFalse("one is left", Library.seen(show, videos) { it == "out" })
        Library.markWatched(show, videos, "tt2:1:2")
        assertTrue("the special and the one to come don't count", Library.seen(show, videos) { it == "out" })
        assertFalse("nor does a show without episodes", Library.seen(show, emptyList()) { true })
    }

    @Test fun `only what was watched is history`() {
        val film = film()
        val begun = show().also { Library.markWatched(it, listOf(Video("tt2:1:1", "", 1, 1, null, null, null)), "tt2:1:1") }
        assertEquals(setOf("tt2"), Library.history(listOf(film, begun)).keys)
        film.play("tt1", 0.9)
        assertEquals(setOf("tt1", "tt2"), Library.history(listOf(film, begun)).keys)
    }
}
