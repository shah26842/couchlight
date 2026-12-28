package dev.alder

import org.junit.Assert.assertEquals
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
}
