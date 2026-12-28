package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeasonEpisodesTest {
    private fun video(season: Int, episode: Int, released: String? = null) =
        Video("tt1:$season:$episode", "Title", season, episode, null, null, released)

    private val videos = listOf(video(0, 1), video(1, 1), video(1, 2), video(2, 1), video(2, 2), video(2, 3, "2999-01-01T00:00:00.000Z"))

    @Test fun onlyTheSeasonThatIsPlayingAsFarAsItHasAired() {
        assertEquals(listOf("tt1:2:1", "tt1:2:2"), seasonEpisodes(videos, "tt1:2:1").map { it.id })
        assertEquals(listOf("tt1:0:1"), seasonEpisodes(videos, "tt1:0:1").map { it.id })
    }

    @Test fun theOnePlayingIsAlwaysThere() {
        assertEquals(listOf("tt1:2:1", "tt1:2:2", "tt1:2:3"), seasonEpisodes(videos, "tt1:2:3").map { it.id })
    }

    @Test fun nothingForAFilmOrAnUnknownEpisode() {
        assertEquals(emptyList<Video>(), seasonEpisodes(emptyList(), "tt1"))
        assertEquals(emptyList<Video>(), seasonEpisodes(videos, "tt1:9:9"))
    }

    private fun current(reached: String?, vararg watched: String) =
        Library.currentEpisode(videos, reached, watched.toSet()) { it == null || it < "2026" }?.id

    @Test fun aShowIsAtTheEpisodeItReached() {
        assertEquals("tt1:1:1", current(null)) // never watched: the first one, not a special
        assertEquals("tt1:2:1", current("tt1:2:1", "tt1:1:1", "tt1:1:2"))
        assertEquals("tt1:0:1", current("tt1:0:1"))
        assertEquals("tt1:1:1", current("tt1", "tt9:1:1")) // the item names the show itself
    }

    @Test fun aWatchedEpisodeIsNotWhereTheShowIs() {
        assertEquals("tt1:1:2", current("tt1:1:1", "tt1:1:1"))
        assertEquals("tt1:2:1", current("tt1:1:1", "tt1:1:1", "tt1:1:2"))
        assertEquals("tt1:2:1", current(null, "tt1:1:1", "tt1:1:2")) // marked in another app
        assertEquals("tt1:2:2", current("tt1:2:2", "tt1:1:1", "tt1:1:2", "tt1:2:1", "tt1:2:2")) // the next one isn't out
        assertEquals("tt1:0:1", current("tt1:0:1", "tt1:0:1", "tt1:1:1"))
        assertEquals(null, Library.currentEpisode(emptyList(), "tt1", emptySet()) { true })
    }

    @Test fun thePlayerNamesTheEpisodesYear() {
        fun video(released: String?) = Video("tt1:1:3", "Three", 1, 3, null, null, released)
        assertEquals("2019", episodeYear(video("2019-05-04T00:00:00.000Z")))
        assertNull(episodeYear(video(null)))
        assertNull(episodeYear(video("soon")))
    }
}
