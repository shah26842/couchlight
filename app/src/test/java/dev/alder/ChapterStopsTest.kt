package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterStopsTest {
    private val markers = listOf(Marker(0L, "Start", MarkerType.CHAPTER), Marker(120_000L, "Intro", MarkerType.INTRO),
        Marker(171_000L, "Episode", MarkerType.CHAPTER))

    private fun stops(markers: List<Marker> = this.markers, at: Long = 0L, back: Long? = null, next: String? = null) =
        ChapterStops.of(markers, 600_000L, "Episode 3", at, back?.let { "Back" to it }, next)

    @Test fun theChaptersAreNamedInOrder() {
        assertEquals(listOf("Start", "Intro", "Episode"), stops().map { it.title })
    }

    @Test fun theNextEpisodeIsTheLastOne() {
        assertEquals(Stop("Next episode", 600_000L, Stop.Kind.NEXT), stops(next = "Next episode").last())
    }

    @Test fun withoutChaptersTheVideoIsOne() {
        assertEquals(listOf("Episode 3", "Next episode"), stops(emptyList(), next = "Next episode").map { it.title })
        assertEquals("one alone says nothing", listOf("Episode 3"), stops(markers.take(1)).map { it.title })
    }

    @Test fun theWayBackIsRightBesideTheChapterThatsPlaying() {
        assertEquals("jumped back", listOf("Start", "Back", "Intro", "Episode", "Next episode"), stops(at = 1_000L, back = 400_000L, next = "Next episode").map { it.title })
        assertEquals("jumped on", listOf("Start", "Intro", "Back", "Episode"), stops(at = 171_000L, back = 5_000L).map { it.title })
    }

    @Test fun chaptersWithoutARealNameAreLeftOut() {
        for (title in listOf("Chapter 6", "Chapter 07", "chapter", "Kapitel 3", "Chapitre 12", "Capítulo 4", "Part 2", "07", "00:12:30.000", "", " # 3 "))
            assertEquals(title, false, ChapterStops.hasName(MkvChapter(0L, title)))
        for (title in listOf("Intro", "The Heist", "Chapter One", "Chapter 3: Holly, Jolly", "Part of the plan", "Partners", "Actors", "Credits", "1984 begins"))
            assertEquals(title, true, ChapterStops.hasName(MkvChapter(0L, title)))
    }

    @Test fun theChapterThatsPlayingIsNeverTheWayBack() {
        val stops = stops(at = 171_000L, back = 400_000L, next = "Next episode")
        assertEquals(0, ChapterStops.here(stops, 0L))
        assertEquals(1, ChapterStops.here(stops, 120_000L))
        assertEquals(2, ChapterStops.here(stops, 500_000L))
        assertEquals("nor the next episode", 2, ChapterStops.here(stops, 600_000L))
        assertEquals("before the first", 0, ChapterStops.here(stops(markers.drop(1)), 6_000L))
    }
}
