package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SeasonsTest {
    private fun tops(count: Int, open: Int) = seasonTops(count, open, head = 100, band = 50, height = 1000)

    @Test fun oneClosedSeasonStaysOnEachSideOfTheOpenOne() {
        assertEquals(listOf(50, 100, 150, 950, 1000), tops(5, open = 2))
    }

    @Test fun theFirstAndLastSeasonShowTwoOnTheSameSide() {
        assertEquals(listOf(100, 900, 950, 1000), tops(4, open = 0))
        assertEquals(listOf(50, 100, 150, 200), tops(4, open = 3)) // the first one is under the title
    }

    @Test fun oneOrTwoSeasonsFillTheScreen() {
        assertEquals(listOf(100), tops(1, open = 0))
        assertEquals(listOf(100, 950), tops(2, open = 0))
        assertEquals(listOf(100, 150), tops(2, open = 1))
    }

    @Test fun theOpenSeasonAlwaysReachesTheNextOne() {
        for (count in 2..9) for (open in 0 until count - 1) {
            val shut = minOf(2, count - 1)
            assertEquals("$count seasons, $open open", 1000 - 100 - shut * 50, tops(count, open).let { it[open + 1] - it[open] })
        }
    }

    @Test fun aSeasonBeginsWhereTheViewerGotTo() {
        assertEquals(0, startIn(listOf(false, false, false)))
        assertEquals(2, startIn(listOf(true, true, false, false)))
        assertEquals(0, startIn(listOf(true, true))) // all of it: from the start again
        assertEquals(1, startIn(listOf(true, false, true)))
    }

    @Test fun aRowStopsMovingWhenItsEndIsInView() {
        fun at(i: Int, count: Int) = rowScroll(i, count, step = 100, gap = 10, extra = 150, room = 600)
        assertEquals(0, at(0, 20))
        assertEquals(300, at(3, 20))
        assertEquals(20 * 100 - 10 + 150 - 600, at(19, 20))
        assertEquals(0, at(3, 4)) // all of them fit
    }

    @Test fun neighboursWithoutAPictureGetOtherColours() {
        for (season in 0..30) for (episode in 1..200) {
            val apart = Math.abs(ownHue(season, episode) - ownHue(season, episode + 1))
            assertTrue("S$season E$episode", minOf(apart, 1 - apart) > .3f)
        }
    }

    @Test fun mixesFromOneColourToTheOther() {
        assertEquals(0xFF102030.toInt(), mix(0xFF102030.toInt(), 0xFFFFFFFF.toInt(), 0f))
        assertEquals(0xFFFFFFFF.toInt(), mix(0xFF102030.toInt(), 0xFFFFFFFF.toInt(), 1f))
        assertEquals(0xFF804020.toInt(), mix(0xFF000000.toInt(), 0xFFFF8040.toInt(), .5f))
    }
}
