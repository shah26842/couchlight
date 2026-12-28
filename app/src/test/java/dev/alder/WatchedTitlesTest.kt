package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchedTitlesTest {
    private fun item(times: Int, watched: String? = null, offset: Long = 0, type: String = "movie") = JSONObject().put("type", type)
        .put("state", JSONObject().put("timesWatched", times).put("timeOffset", offset).apply { watched?.let { put("watched", it) } })

    @Test
    fun onlyTitlesOfWhichMoreOrLessWasWatchedAreLookedAtAgain() {
        val before = mapOf("film" to item(1), "show" to item(3, "a:3:x"), "gone" to item(1), "same" to item(2, "b:2:y"))
        val after = mapOf("film" to item(1, offset = 90_000), "show" to item(4, "a:4:z"), "new" to item(1), "same" to item(2, "b:2:y"))
        assertEquals(setOf("show", "gone", "new"), WatchedTitles.changedTitles(before, after))
        assertEquals(emptySet<String>(), WatchedTitles.changedTitles(before, before))
    }

    @Test
    fun aFilmCountsOnceItWasWatchedAndStaysSoWhileItIsWatchedAgain() {
        assertFalse(Library.seen(null, emptyList()) { true })
        assertFalse(Library.seen(item(0, offset = 90_000), emptyList()) { true })
        assertTrue(Library.seen(item(1), emptyList()) { true })
        assertTrue(Library.seen(item(1, offset = 90_000), emptyList()) { true })
    }

    @Test
    fun aShowWithoutKnownEpisodesDoesNotCount() = assertFalse(Library.seen(item(9, type = "series"), emptyList()) { true })
}
