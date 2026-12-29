package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpNextTest {
    private val minute = 60_000L
    private fun at(duration: Long, vararg known: Long) = UpNext.at(duration, UpNext.credits(duration, known.toList()))
    private fun chapters(vararg titles: String) = titles.mapIndexed { i, title -> MkvChapter(i * minute, title) }

    @Test fun itsOfferedWhenTheCreditsStart() {
        assertEquals(47 * minute, at(50 * minute, 47 * minute))
        assertEquals("only just enough time", 50 * minute - 15_000L, at(50 * minute, 50 * minute - 15_000L))
    }

    @Test fun aTimingOfALongerReleaseIsNotWaitedFor() {
        assertEquals("after the end", 47 * minute - 45_000L, at(47 * minute, 49 * minute))
        assertEquals("right before it", 47 * minute - 45_000L, at(47 * minute, 47 * minute - 5_000L))
        assertEquals("the other database's is right", 46 * minute, at(47 * minute, 49 * minute, 46 * minute))
    }

    @Test fun nothingFromTheFirstHalfAreTheCredits() {
        assertEquals(47 * minute - 45_000L, at(47 * minute, 2 * minute))
    }

    @Test fun withoutATimingItNeverTakesMoreThanTheFinalMinute() {
        assertEquals(10 * minute - 20_000L, at(10 * minute))
        assertEquals(24 * minute - 24_000L, at(24 * minute))
        assertEquals(60 * minute - 45_000L, at(60 * minute))
    }

    @Test fun beforeTheLengthIsKnownNoTimingFits() {
        assertEquals(0L, UpNext.credits(0L, listOf(47 * minute)))
    }

    @Test fun theFilesOwnChaptersNameTheCredits() {
        for (title in listOf("Credits", "End Credits", "Closing credits", "Ending", "ED", "ED2", "Outro", " End titles ", "Ending Theme"))
            assertEquals(title, listOf(minute), UpNext.inChapters(chapters("Part 1", title)))
        for (title in listOf("Opening Credits", "After the credits", "Post-credits scene", "Ed and Lorraine", "The end of the world", "Chapter 12", "Opening"))
            assertEquals(title, emptyList<Long>(), UpNext.inChapters(chapters("Part 1", title)))
    }

    @Test fun aLastChapterNearTheEndIsProbablyTheCredits() {
        assertTrue(UpNext.probably(50 * minute, 46 * minute))
        assertTrue("a short episode", UpNext.probably(10 * minute, 9 * minute))
        assertFalse("the last act", UpNext.probably(50 * minute, 40 * minute))
        assertFalse("still the story in a short one", UpNext.probably(10 * minute, 7 * minute))
        assertFalse("nothing to see any more", UpNext.probably(50 * minute, 50 * minute - 5_000L))
        assertFalse("no chapters", UpNext.probably(50 * minute, 0L))
        assertFalse("before the length is known", UpNext.probably(0L, 0L))
    }

    @Test fun itStartsByItselfSoonOnlyOnceTheCreditsRunForSure() {
        assertEquals(7_000L, UpNext.rest(0L, 3 * minute, sure = true))
        assertEquals("the end comes first", null, UpNext.rest(0L, 5_000L, sure = true))
        assertEquals("maybe still the story, so the end does it", null, UpNext.rest(0L, 45_000L, sure = false))
    }

    @Test fun itsTimeGoesOnWhereItWas() {
        assertEquals(3_000L, UpNext.rest(4_000L, 3 * minute, sure = true))
        assertEquals("over", 0L, UpNext.rest(9_000L, 3 * minute, sure = true))
        assertEquals(4 / 7f, UpNext.part(4_000L, 3 * minute, 4 * minute, sure = true), .001f)
        assertEquals(1f, UpNext.part(9_000L, 3 * minute, 4 * minute, sure = true), 0f)
    }

    @Test fun untilTheEndItsButtonFillsUpWithTheEpisode() {
        assertEquals(0f, UpNext.part(0L, 40_000L, 40_000L, sure = false), 0f)
        assertEquals("however long someone waited", .75f, UpNext.part(90_000L, 10_000L, 40_000L, sure = false), .001f)
        assertEquals("known, but the end is near", .5f, UpNext.part(2_000L, 2_000L, 4_000L, sure = true), .001f)
        assertEquals("before anything is known", 1f, UpNext.part(0L, 0L, 0L, sure = false), 0f)
    }
}
