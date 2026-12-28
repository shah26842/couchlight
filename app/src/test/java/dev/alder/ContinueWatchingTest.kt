package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContinueWatchingTest {
    @Test
    fun shelfAndPlaybackAgreeOnSavedProgress() {
        val movie = entry("movie", "movie", 29_000, 7_560_000)
        val credits = entry("credits", "movie", 90_000, 100_000)
        val shortEpisode = entry("short", "series", 75_000, 100_000)
        val pending = entry("pending", "series", 1, 100_000)
        val unknownDuration = entry("unknown", "series", 31_000, 0)

        assertEquals(listOf(movie, shortEpisode, pending, unknownDuration),
            Library.continueWatching(listOf(movie, credits, shortEpisode, pending, unknownDuration)))
        assertEquals(29_000L, Library.resumeAt(movie, "movie"))
        assertEquals(0L, Library.resumeAt(credits, "credits"))
        assertEquals(75_000L, Library.resumeAt(shortEpisode, "short:1:2"))
        assertEquals(0L, Library.resumeAt(shortEpisode, "short:1:1"))
        assertEquals(0L, Library.resumeAt(pending, "pending:1:2"))
        assertEquals(31_000L, Library.resumeAt(unknownDuration, "unknown:1:2"))

        Library.stopped(credits, null)
        assertEquals(0L, credits.state.optLong("timeOffset"))
    }

    @Test
    fun anEpisodeLeftForTheNextOneAtItsCreditsIsFinished() {
        val early = entry("show:1:1", "series", 70_000, 100_000)
        Library.stopped(early, "show:1:2")
        assertEquals("only stopped there", 70_000L, early.state.optLong("timeOffset"))
        Library.stopped(early, "show:1:2", finished = true)
        assertEquals("show:1:2", early.state.optString("video_id"))
        assertEquals("the next one is due", 1L, early.state.optLong("timeOffset"))
    }

    @Test
    fun releaseCheckOnlyAppliesToPendingEpisodes() {
        val pending = entry("pending", "series", 1, 100_000)
        val playing = entry("playing", "series", 12_000, 100_000)
        val checked = mutableListOf<String>()

        val visible = Library.continueWatching(listOf(pending, playing)) { _, videoId ->
            checked += videoId
            true
        }

        assertEquals(listOf("pending:1:2"), checked)
        assertEquals(listOf(playing), visible)
    }

    @Test
    fun episodeLabelsUseNumbersFromStructuredIds() {
        assertEquals(1 to 3, episodeNumbers("tt123:1:3"))
        assertEquals(0 to 2, episodeNumbers("tt123:0:2"))
        assertNull(episodeNumbers("addon:e:eyJzZXJpZXMi"))
        assertNull(episodeNumbers("tt123:1:0"))
        assertNull(episodeNumber(-1, 4))
    }

    @Test
    fun newEpisodeCountCountsAiredEpisodesAfterLastWatched() {
        val videos = listOf(
            Video("s:0:1", "Special", 0, 1, null, null, "2026-01-01"),
            Video("s:1:1", "Pilot", 1, 1, null, null, "2026-01-01"),
            Video("s:1:2", "Second", 1, 2, null, null, "2026-01-08"),
            Video("s:2:1", "Return", 2, 1, null, null, "2026-10-01"),
            Video("s:2:2", "Next", 2, 2, null, null, "2026-10-08"),
            Video("s:2:3", "Future", 2, 3, null, null, "2099-01-01"),
        )
        val isAired: (String?) -> Boolean = { it == null || it < "2026-11-01" }

        val seen = setOf("s:1:1", "s:1:2")
        fun count(mode: String, seen: Set<String>, last: String = "2026-09-01T00:00:00.000Z", type: String = "series", noNotif: Boolean = false) =
            Library.newEpisodeCount(type, noNotif, seen, videos, mode, last, isAired)

        assertEquals(0, count("aired", emptySet()))
        assertEquals(0, count("aired", seen, noNotif = true))
        assertEquals(0, count("aired", setOf("s:1:1"), type = "movie"))
        assertEquals(0, count("off", seen))
        // Newly aired: only episodes out after the last watch.
        assertEquals(2, count("aired", seen))
        assertEquals(1, count("aired", seen, last = "2026-10-05T00:00:00.000Z"))
        assertEquals(0, count("aired", setOf("s:1:1"), last = "2026-10-09T00:00:00.000Z"))
        // Current season: the rest of the season of the next episode, never later seasons.
        assertEquals(1, count("season", setOf("s:1:1")))
        assertEquals(2, count("season", seen))
        assertEquals(0, count("season", setOf("s:2:2")))

        val long = (1..12).flatMap { s -> (1..24).map { e -> Video("s:$s:$e", "E", s, e, null, null, "2010-01-01") } }
        assertEquals(23, Library.newEpisodeCount("series", false, setOf("s:1:1"), long, "season", "2026-01-01T00:00:00Z", isAired))
        assertEquals(0, Library.newEpisodeCount("series", false, setOf("s:1:1"), long, "aired", "2026-01-01T00:00:00Z", isAired))
    }

    private fun entry(id: String, type: String, offset: Long, duration: Long) =
        Library.newItem(id, type, id, null).apply {
            state.put("lastWatched", "2026-11-12T12:00:00.000Z")
                .put("timeOffset", offset).put("duration", duration)
            if (type == "series") state.put("video_id", "$id:1:2")
        }

    @Test fun `not for me is a hidden mark beside the title`() {
        val id = Library.notForMeId("movie", "tt0111161")
        val mark = Library.newItem(id, "other", "A film", null)
        Library.setMark(mark, true)
        org.junit.Assert.assertEquals(setOf("tt0111161"), Library.notForMe(listOf(mark, Library.newItem("tt1", "movie", "Another", null))))
        org.junit.Assert.assertFalse(Library.inList(mark))
        org.junit.Assert.assertTrue(Library.continueWatching(listOf(mark)).isEmpty())
        Library.setMark(mark, false)
        org.junit.Assert.assertTrue(Library.notForMe(listOf(mark)).isEmpty())
    }

    @Test fun `a like here counts over Stremio's own, and not for me over both`() {
        fun like(id: String, on: Boolean) = Library.newItem(Library.likedId("movie", id), "other", "A film", null).also { Library.setMark(it, on) }
        val not = Library.newItem(Library.notForMeId("series", "tt4"), "other", "A show", null).also { Library.setMark(it, true) }
        val items = listOf(like("tt1", true), like("tt2", false), not)
        org.junit.Assert.assertEquals(setOf("tt1", "tt3"), Library.liked(items, setOf("tt2", "tt3", "tt4")))
        org.junit.Assert.assertEquals(setOf("tt1", "tt2", "tt4"), Library.markedHere(items))
        org.junit.Assert.assertEquals("movie" to "tt1", Library.likedTitle(items[0].getString("_id")))
    }

    @Test fun `an episode or the whole show can be marked`() {
        val out = "2020-01-01"
        val videos = listOf(1 to 1, 1 to 2, 2 to 1, 2 to 2).map { (s, e) -> Video("tt9:$s:$e", "E", s, e, null, null, if (s == 2 && e == 2) "2099-01-01" else out) } +
            Video("tt9:0:1", "Special", 0, 1, null, null, out)
        val aired = { released: String? -> released == out }
        val item = entry("tt9", "series", 600_000, 1_200_000)
        Library.markEpisode(item, videos, videos[1], true)
        org.junit.Assert.assertEquals(setOf("tt9:1:2"), Library.watched(item, videos))
        org.junit.Assert.assertEquals("tt9:2:1", Library.savedVideoId(item))
        org.junit.Assert.assertTrue(Library.nextEpisodePending(item)) // it was in Continue Watching, so the next one is
        Library.markShow(item, videos, true, aired)
        org.junit.Assert.assertEquals(setOf("tt9:1:1", "tt9:1:2", "tt9:2:1"), Library.watched(item, videos))
        org.junit.Assert.assertEquals("tt9:2:2", Library.savedVideoId(item)) // still to come
        org.junit.Assert.assertTrue(Library.continueWatching(listOf(item)).isEmpty())
        Library.markShow(item, videos, false, aired)
        org.junit.Assert.assertTrue(Library.watched(item, videos).isEmpty())
        org.junit.Assert.assertEquals(0, item.state.getInt("timesWatched"))
        org.junit.Assert.assertEquals("tt9:1:1", Library.savedVideoId(item))
        Library.markShow(item, videos.take(3), true, aired) // an ended show
        org.junit.Assert.assertEquals(1, item.state.getInt("flaggedWatched"))
        org.junit.Assert.assertEquals("tt9:2:1", Library.savedVideoId(item))
    }

    @Test fun `a film can be marked watched and unwatched`() {
        val film = Library.newItem("tt1", "movie", "A film", null)
        Library.markTitleWatched(film)
        org.junit.Assert.assertEquals(1, film.getJSONObject("state").getInt("timesWatched"))
        Library.markTitleUnwatched(film)
        org.junit.Assert.assertEquals(0, film.getJSONObject("state").getInt("timesWatched"))
        org.junit.Assert.assertEquals(0, film.getJSONObject("state").getInt("flaggedWatched"))
    }
}
