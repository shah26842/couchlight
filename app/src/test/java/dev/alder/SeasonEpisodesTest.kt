package dev.alder

import org.junit.Assert.assertEquals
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

    @Test fun thePlayerNamesTheEpisodesYear() {
        fun video(released: String?) = Video("tt1:1:3", "Three", 1, 3, null, null, released)
        assertEquals("S1 E3  ·  2019", episodeLine(video("2019-05-04T00:00:00.000Z")))
        assertEquals("S1 E3", episodeLine(video(null)))
        assertEquals("S1 E3", episodeLine(video("soon")))
    }
}
